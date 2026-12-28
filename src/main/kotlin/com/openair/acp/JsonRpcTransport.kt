package com.openair.acp

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class JsonRpcException(
    val code: Int,
    override val message: String,
    val data: JsonElement? = null,
) : RuntimeException(message) {
    companion object {
        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val INTERNAL_ERROR = -32603
        const val AUTH_REQUIRED = -32000
        const val RESOURCE_NOT_FOUND = -32002
        const val REQUEST_CANCELLED = -32800

        fun isAuthRequired(code: Int, message: String): Boolean {
            if (code == AUTH_REQUIRED) return true
            val lower = message.lowercase()
            val words = lower.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            if (words.any {
                    it == "auth" ||
                        it.startsWith("authenticat") ||
                        it.startsWith("authoriz") ||
                        it.startsWith("unauthenticat") ||
                        it.startsWith("unauthoriz") ||
                        it.startsWith("oauth")
                }
            ) {
                return true
            }
            for (i in 0 until words.size - 2) {
                if (words[i] == "not" && words[i + 1] == "logged" && words[i + 2] == "in") return true
            }
            for (i in 0 until words.size - 1) {
                val a = words[i]
                val b = words[i + 1]
                if ((a == "logged" && b == "out") ||
                    (a == "sign" && b == "in") ||
                    (a == "log" && b == "in") ||
                    (a == "login" && b == "required")
                ) {
                    return true
                }
            }
            return false
        }
    }
}

interface RpcHandler {
    fun onNotification(method: String, params: JsonObject)
    fun onRequest(method: String, params: JsonObject): JsonElement
    fun onClosed(stderrTail: String) {}
}

/**
 * Newline-delimited JSON-RPC 2.0 transport over child process stdio.
 */
class JsonRpcTransport(
    private val process: Process,
    private val handler: RpcHandler,
    private val name: String = "acp",
) : Closeable {
    private val gson = Gson()
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
    private val writeLock = Any()
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JsonElement>>()
    private val closed = AtomicBoolean(false)
    private val closedFuture = CompletableFuture<Unit>()

    private val stderrLines = ArrayDeque<String>()
    private val stderrLock = Any()
    private val requestExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "openair-$name-req").apply { isDaemon = true }
    }

    init {
        Thread(::readStdoutLoop, "openair-$name-stdout").apply {
            isDaemon = true
            start()
        }
        Thread(::readStderrLoop, "openair-$name-stderr").apply {
            isDaemon = true
            start()
        }
    }

    fun isClosed(): Boolean = closed.get()

    fun closedFuture(): CompletableFuture<Unit> = closedFuture

    fun stderrTail(): String = synchronized(stderrLock) {
        stderrLines.joinToString("\n")
    }

    fun request(method: String, params: JsonObject): CompletableFuture<JsonElement> {
        if (closed.get()) {
            return CompletableFuture.failedFuture(JsonRpcException(JsonRpcException.INTERNAL_ERROR, "Agent connection is closed"))
        }
        val id = nextId.getAndIncrement()
        val future = CompletableFuture<JsonElement>()
        pending[id] = future
        val msg = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("id", id)
            addProperty("method", method)
            add("params", params)
        }
        try {
            sendRaw(msg)
        } catch (e: Exception) {
            pending.remove(id)
            future.completeExceptionally(
                JsonRpcException(JsonRpcException.INTERNAL_ERROR, "Failed to write $method: ${e.message}"),
            )
        }
        return future
    }

    fun notify(method: String, params: JsonObject) {
        if (closed.get()) return
        val msg = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("method", method)
            add("params", params)
        }
        try {
            sendRaw(msg)
        } catch (_: Exception) {
            // Process may already be shutting down.
        }
    }

    private fun sendRaw(json: JsonObject) {
        val line = gson.toJson(json)
        synchronized(writeLock) {
            writer.write(line)
            writer.write("\n")
            writer.flush()
        }
    }

    private fun readStdoutLoop() {
        try {
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || !trimmed.startsWith("{")) continue
                    val obj = try {
                        JsonParser.parseString(trimmed).takeIf { it.isJsonObject }?.asJsonObject
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    dispatchMessage(obj)
                }
            }
        } catch (_: Exception) {
            // Stream closed during shutdown.
        } finally {
            shutdownInternal()
        }
    }

    private fun dispatchMessage(msg: JsonObject) {
        val hasMethod = msg.get("method")?.takeIf { it.isJsonPrimitive } != null
        val idElem = msg.get("id")?.takeIf { !it.isJsonNull }

        if (hasMethod && idElem != null) {
            val method = msg.get("method").asString
            val params = msg.get("params")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
            requestExecutor.submit {
                handleIncomingRequest(idElem, method, params)
            }
        } else if (hasMethod) {
            val method = msg.get("method").asString
            val params = msg.get("params")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
            try {
                handler.onNotification(method, params)
            } catch (_: Exception) {
                // Do not kill the reader thread on malformed notifications.
            }
        } else if (idElem != null && idElem.isJsonPrimitive && idElem.asJsonPrimitive.isNumber) {
            val id = idElem.asLong
            val future = pending.remove(id) ?: return
            val errObj = msg.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
            if (errObj != null) {
                val code = errObj.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: JsonRpcException.INTERNAL_ERROR
                val message = errObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "RPC error $code"
                val data = errObj.get("data")?.takeIf { !it.isJsonNull }
                future.completeExceptionally(JsonRpcException(code, message, data))
            } else {
                val result = msg.get("result") ?: JsonNull.INSTANCE
                future.complete(result)
            }
        }
    }

    private fun handleIncomingRequest(idElem: JsonElement, method: String, params: JsonObject) {
        val response = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", idElem)
        }
        try {
            val result = handler.onRequest(method, params)
            response.add("result", result)
        } catch (e: JsonRpcException) {
            response.add("error", JsonObject().apply {
                addProperty("code", e.code)
                addProperty("message", e.message)
                e.data?.let { add("data", it) }
            })
        } catch (e: Exception) {
            response.add("error", JsonObject().apply {
                addProperty("code", JsonRpcException.INTERNAL_ERROR)
                addProperty("message", e.message ?: "Internal client error")
            })
        }
        if (!closed.get()) {
            try {
                sendRaw(response)
            } catch (_: Exception) {
                // Connection closed while answering.
            }
        }
    }

    private fun readStderrLoop() {
        try {
            BufferedReader(InputStreamReader(process.stderrStreamSafe(), StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    synchronized(stderrLock) {
                        stderrLines.addLast(line)
                        while (stderrLines.size > MAX_STDERR_LINES) {
                            stderrLines.removeFirst()
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Stream closed.
        }
    }

    private fun Process.stderrStreamSafe() = this.errorStream

    private fun shutdownInternal() {
        if (!closed.compareAndSet(false, true)) return
        val tail = stderrTail()
        val cause = JsonRpcException(
            JsonRpcException.INTERNAL_ERROR,
            if (tail.isBlank()) "Agent process exited unexpectedly." else "Agent process exited:\n$tail",
        )
        pending.entries.toList().forEach { (id, future) ->
            if (pending.remove(id, future)) {
                future.completeExceptionally(cause)
            }
        }
        requestExecutor.shutdownNow()
        closedFuture.complete(Unit)
        try {
            handler.onClosed(tail)
        } catch (_: Exception) {
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val tail = stderrTail()
            val cause = JsonRpcException(JsonRpcException.REQUEST_CANCELLED, "Agent connection closed.")
            pending.entries.toList().forEach { (id, future) ->
                if (pending.remove(id, future)) {
                    future.completeExceptionally(cause)
                }
            }
            try {
                synchronized(writeLock) {
                    writer.close()
                }
            } catch (_: Exception) {
            }
            try {
                if (!process.waitFor(400, TimeUnit.MILLISECONDS)) {
                    process.descendants().forEach { runCatching { it.destroy() } }
                    process.destroy()
                    if (!process.waitFor(800, TimeUnit.MILLISECONDS)) {
                        process.descendants().forEach { runCatching { it.destroyForcibly() } }
                        process.destroyForcibly()
                    }
                }
            } catch (_: Exception) {
                runCatching { process.destroyForcibly() }
            }
            requestExecutor.shutdownNow()
            closedFuture.complete(Unit)
            runCatching { handler.onClosed(tail) }
        }
    }

    companion object {
        private const val MAX_STDERR_LINES = 30

        fun spawn(
            command: List<String>,
            cwd: Path,
            env: Map<String, String>,
            handler: RpcHandler,
            name: String = "acp",
        ): JsonRpcTransport {
            val pb = ProcessBuilder(command)
                .directory(cwd.toFile())
            pb.environment().apply {
                clear()
                putAll(env)
            }
            val process = pb.start()
            return JsonRpcTransport(process, handler, name)
        }
    }
}
