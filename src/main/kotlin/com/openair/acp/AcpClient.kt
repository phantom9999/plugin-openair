package com.openair.acp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.openair.session.AgentConfigOption
import java.io.Closeable
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

interface AcpEventListener {
    fun onSessionUpdate(sessionId: String, update: JsonObject)
    fun onPermissionRequest(sessionId: String, params: JsonObject): JsonObject
    fun onClosed(stderrTail: String) {}
}

/**
 * High-level ACP client wrapping one agent child process.
 */
class AcpClient private constructor(
    val spec: ProviderSpec,
    val negotiated: Negotiated,
    private val dialect: AcpDialect,
    private val transport: JsonRpcTransport,
) : Closeable {

    fun isClosed(): Boolean = transport.isClosed()

    fun newSession(cwd: Path, ephemeral: Boolean = false): CompletableFuture<JsonObject> {
        val params = JsonObject().apply {
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
            add("mcpServers", JsonArray())
            if (ephemeral) {
                add("_meta", JsonObject().apply {
                    add("openidea", JsonObject().apply {
                        addProperty("ephemeral", true)
                    })
                })
            }
        }
        return dialect.request("session/new", params)
    }

    fun loadOrResumeSession(sessionId: String, cwd: Path): CompletableFuture<JsonObject> {
        val params = JsonObject().apply {
            addProperty("sessionId", sessionId)
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
            add("mcpServers", JsonArray())
        }
        return dialect.request("session/load", params)
    }

    fun prompt(sessionId: String, text: String): CompletableFuture<JsonObject> {
        val params = JsonObject().apply {
            addProperty("sessionId", sessionId)
            add("prompt", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "text")
                    addProperty("text", text)
                })
            })
        }
        return dialect.request("session/prompt", params)
    }

    fun cancel(sessionId: String) {
        dialect.notify("session/cancel", JsonObject().apply {
            addProperty("sessionId", sessionId)
        })
    }

    fun setConfig(sessionId: String, option: AgentConfigOption, value: String): CompletableFuture<JsonObject> {
        val (method, params) = AcpConfigParser.buildSetRequest(option, value)
        params.addProperty("sessionId", sessionId)
        return dialect.request(method, params)
    }

    fun closeSession(sessionId: String) {
        if (!negotiated.supportsClose || transport.isClosed()) return
        try {
            dialect.request("session/close", JsonObject().apply {
                addProperty("sessionId", sessionId)
            }).get(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
            // Best-effort close.
        }
    }

    override fun close() {
        transport.close()
    }

    companion object {
        const val CLIENT_NAME = "openair-clion"
        const val CLIENT_VERSION = "0.1.0"
        private const val INIT_TIMEOUT_SECONDS = 30L

        fun connect(
            spec: ProviderSpec,
            cwd: Path,
            listener: AcpEventListener,
        ): AcpClient {
            val commandLine = ProviderRegistry.resolveCommandLine(spec)
            val env = ShellEnvResolver.mergedEnv(spec.env)
            val rpcHandler = object : RpcHandler {
                override fun onNotification(method: String, params: JsonObject) {
                    if (method != "session/update") return
                    val sessionId = params.str("sessionId") ?: return
                    val update = params.obj("update") ?: return
                    listener.onSessionUpdate(sessionId, update)
                }

                override fun onRequest(method: String, params: JsonObject): JsonElement {
                    if (method == "session/request_permission") {
                        val sessionId = params.str("sessionId") ?: ""
                        return listener.onPermissionRequest(sessionId, params)
                    }
                    throw JsonRpcException(
                        JsonRpcException.METHOD_NOT_FOUND,
                        "Unsupported client request: $method",
                    )
                }

                override fun onClosed(stderrTail: String) {
                    listener.onClosed(stderrTail)
                }
            }
            val dialect = AcpDialect(rpcHandler)
            val transport = JsonRpcTransport.spawn(
                command = commandLine,
                cwd = cwd,
                env = env,
                handler = dialect,
                name = spec.id,
            )
            dialect.transport = transport
            return try {
                val negotiated = dialect.initialize(CLIENT_NAME, CLIENT_VERSION)
                    .get(INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                AcpClient(spec, negotiated, dialect, transport)
            } catch (e: Exception) {
                val tail = transport.stderrTail()
                transport.close()
                val msg = e.cause?.message ?: e.message ?: "Initialize failed"
                val detail = if (tail.isNotBlank()) "$msg\n$tail" else msg
                throw IllegalStateException("Failed to initialize ${spec.name}: $detail", e)
            }
        }
    }
}
