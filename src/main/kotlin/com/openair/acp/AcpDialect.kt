package com.openair.acp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class Negotiated(
    val generation: Int,
    val capabilities: JsonObject,
    val agentName: String?,
    val agentVersion: String?,
    val authMethods: List<JsonObject>,
) {
    val loadSession: Boolean
        get() = capabilities.bool("loadSession") == true || hasSessionCapability("resume")

    val resumeInsteadOfLoad: Boolean
        get() = capabilities.bool("loadSession") != true && hasSessionCapability("resume")

    val supportsImage: Boolean
        get() = capabilities.obj("promptCapabilities")?.bool("image") == true

    val supportsEmbeddedContext: Boolean
        get() = capabilities.obj("promptCapabilities")?.bool("embeddedContext") == true

    val supportsMcpStdio: Boolean
        get() = capabilities.obj("mcpCapabilities")?.bool("stdio") ?: (generation == 1)

    val supportsMcpHttp: Boolean
        get() = capabilities.obj("mcpCapabilities")?.bool("http") == true

    val supportsFork: Boolean
        get() = hasSessionCapability("fork")

    val supportsClose: Boolean
        get() = hasSessionCapability("close")

    val supportsList: Boolean
        get() = hasSessionCapability("list")

    val supportsOptions: Boolean
        get() = hasSessionCapability("options")

    fun hasSessionCapability(name: String): Boolean {
        val el = capabilities.obj("sessionCapabilities")?.get(name)
        return el != null && !el.isJsonNull
    }

    companion object {
        fun fromInitialize(response: JsonObject): Negotiated {
            val info = response.obj("info")
            if (info == null) {
                val agentInfo = response.obj("agentInfo")
                val authMethods = response.arr("authMethods")
                    ?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject?.deepCopy() }
                    .orEmpty()
                return Negotiated(
                    generation = 1,
                    capabilities = response.obj("agentCapabilities")?.deepCopy() ?: JsonObject(),
                    agentName = agentInfo?.str("name"),
                    agentVersion = agentInfo?.str("version"),
                    authMethods = authMethods,
                )
            }

            val caps = response.obj("capabilities")
            val session = caps?.obj("session")
            val prompt = session?.obj("prompt")
            val mcp = session?.obj("mcp")
            fun has(obj: JsonObject?, key: String): Boolean {
                val el = obj?.get(key)
                return el != null && !el.isJsonNull
            }

            val capabilities = JsonObject().apply {
                addProperty("loadSession", session != null)
                add("promptCapabilities", JsonObject().apply {
                    addProperty("image", has(prompt, "image"))
                    addProperty("audio", has(prompt, "audio"))
                    addProperty("documents", has(prompt, "documents"))
                    addProperty("embeddedContext", has(prompt, "embeddedContext"))
                })
                add("mcpCapabilities", JsonObject().apply {
                    addProperty("http", has(mcp, "http"))
                    addProperty("sse", false)
                    addProperty("stdio", has(mcp, "stdio"))
                })
                if (session != null) {
                    add("sessionCapabilities", JsonObject().apply {
                        add("list", JsonObject())
                        add("resume", JsonObject())
                        add("close", JsonObject())
                        for (key in listOf("fork", "delete", "additionalDirectories", "options")) {
                            if (has(session, key)) {
                                add(key, JsonObject())
                            }
                        }
                    })
                }
                caps?.obj("_meta")?.let { add("_meta", it.deepCopy()) }
            }

            val authMethods = response.arr("authMethods")?.mapNotNull { el ->
                val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
                val methodId = obj.remove("methodId") ?: return@mapNotNull null
                obj.deepCopy().apply {
                    add("id", methodId.deepCopy())
                }
            }.orEmpty()

            return Negotiated(
                generation = 2,
                capabilities = capabilities,
                agentName = info.str("name"),
                agentVersion = info.str("version"),
                authMethods = authMethods,
            )
        }
    }
}

/**
 * Dual-generation ACP dialect adapter (v1 and v2 draft).
 * Mirrors OpenIDEA `crates/ide-agent/src/acp/mod.rs`.
 */
class AcpDialect(
    private val inner: RpcHandler,
) : RpcHandler {
    private val generation = AtomicInteger(0)
    private val resumeLoad = AtomicBoolean(false)
    private val normalizer = AcpNormalizer()
    private val normLock = Any()

    private class PendingTurn(
        val done: CompletableFuture<JsonObject>,
        @Volatile var started: Boolean = false,
    )

    private val turns = ConcurrentHashMap<String, PendingTurn>()
    lateinit var transport: JsonRpcTransport

    fun generation(): Int = generation.get()

    fun isV2(): Boolean = generation.get() == 2

    fun initialize(clientName: String, clientVersion: String): CompletableFuture<Negotiated> {
        val params = initializeParams(clientName, clientVersion)
        return transport.request("initialize", params).thenApply { el ->
            val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: JsonObject()
            val negotiated = Negotiated.fromInitialize(obj)
            generation.set(negotiated.generation)
            resumeLoad.set(negotiated.resumeInsteadOfLoad)
            negotiated
        }
    }

    fun request(method: String, params: JsonObject): CompletableFuture<JsonObject> {
        val body = params.deepCopy()
        return if (isV2()) {
            requestV2(method, body)
        } else {
            if (method == "session/load" || method == "session/resume") {
                body.remove("replayFrom")
            }
            val actualMethod = if (method == "session/load" && resumeLoad.get()) "session/resume" else method
            transport.request(actualMethod, body).thenApply { el ->
                el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: JsonObject()
            }
        }
    }

    fun notify(method: String, params: JsonObject) {
        transport.notify(method, params)
    }

    private fun requestV2(method: String, params: JsonObject): CompletableFuture<JsonObject> {
        val sessionId = params.str("sessionId")
        return when (method) {
            "session/prompt" -> promptV2(params)

            "session/load", "session/resume", "session/fork" -> {
                val actual = if (method == "session/load") "session/resume" else method
                transport.request(actual, params).thenApply { el ->
                    val response = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: JsonObject()
                    deliverSetupCommands(response.str("sessionId") ?: sessionId, response)
                    response
                }
            }

            "session/new" -> {
                transport.request(method, params).thenApply { el ->
                    val response = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: JsonObject()
                    deliverSetupCommands(response.str("sessionId"), response)
                    response
                }
            }

            else -> {
                if (method == "session/set_config_option" && !params.has("type")) {
                    val isBool = params.get("value")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean } == true
                    params.addProperty("type", if (isBool) "boolean" else "id")
                }
                val actual = when (method) {
                    "authenticate" -> "auth/login"
                    "logout" -> "auth/logout"
                    else -> method
                }
                transport.request(actual, params).thenApply { el ->
                    el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: JsonObject()
                }
            }
        }
    }

    private fun promptV2(params: JsonObject): CompletableFuture<JsonObject> {
        val sessionId = params.str("sessionId") ?: ""
        val done = CompletableFuture<JsonObject>()
        val turn = PendingTurn(done)
        turns[sessionId] = turn
        done.whenComplete { _, _ -> turns.remove(sessionId, turn) }

        transport.request("session/prompt", params).whenComplete { _, err ->
            if (err != null) {
                val cause = if (err is java.util.concurrent.CompletionException && err.cause != null) err.cause!! else err
                if (cause is JsonRpcException && cause.code == JsonRpcException.REQUEST_CANCELLED) {
                    done.complete(JsonObject().apply { addProperty("stopReason", "cancelled") })
                } else {
                    done.completeExceptionally(cause)
                }
            }
        }
        return done
    }

    private fun deliverSetupCommands(sessionId: String?, response: JsonObject) {
        if (sessionId == null) return
        val commands = response.arr("availableCommands") ?: return
        val rawUpdate = JsonObject().apply {
            addProperty("sessionUpdate", "available_commands_update")
            add("availableCommands", commands.deepCopy())
        }
        val normalized = synchronized(normLock) {
            normalizer.normalize(sessionId, rawUpdate)
        }
        for (u in normalized) {
            inner.onNotification("session/update", JsonObject().apply {
                addProperty("sessionId", sessionId)
                add("update", u)
            })
        }
    }

    private fun onStateUpdate(sessionId: String, update: JsonObject) {
        val turn = turns[sessionId] ?: return
        val stop = update.str("stopReason")
        when (update.str("state")) {
            "idle" -> {
                if (!turn.started && stop == null) return
            }
            null -> return
            else -> {
                turn.started = true
                return
            }
        }
        turns.remove(sessionId, turn)
        val errObj = update.obj("error")
        if (errObj != null || stop == "error") {
            val code = errObj?.num("code")?.toInt() ?: JsonRpcException.INTERNAL_ERROR
            val message = errObj?.str("message") ?: "The agent stopped with an error."
            val data = errObj?.get("data")?.takeIf { !it.isJsonNull }
            turn.done.completeExceptionally(JsonRpcException(code, message, data))
        } else {
            val result = JsonObject().apply {
                addProperty("stopReason", stop ?: "end_turn")
                update.get("usage")?.takeIf { !it.isJsonNull }?.let { add("usage", it.deepCopy()) }
            }
            turn.done.complete(result)
        }
    }

    override fun onNotification(method: String, params: JsonObject) {
        if (method != "session/update") {
            inner.onNotification(method, params)
            return
        }
        if (!isV2()) {
            inner.onNotification(method, params)
            return
        }
        val sessionId = params.str("sessionId") ?: return
        val update = params.obj("update") ?: return
        when (update.str("sessionUpdate")) {
            "state_update" -> {
                onStateUpdate(sessionId, update)
                return
            }
            "user_message" -> {
                turns[sessionId]?.started = true
            }
        }
        val normalized = synchronized(normLock) {
            normalizer.normalize(sessionId, update)
        }
        for (u in normalized) {
            val copy = params.deepCopy()
            copy.add("update", u)
            inner.onNotification(method, copy)
        }
    }

    override fun onRequest(method: String, params: JsonObject): JsonElement {
        if (method == "session/request_permission" && isV2()) {
            return inner.onRequest(method, v1PermissionRequest(params))
        }
        return inner.onRequest(method, params)
    }

    override fun onClosed(stderrTail: String) {
        val cause = JsonRpcException(
            JsonRpcException.INTERNAL_ERROR,
            if (stderrTail.isBlank()) "Agent connection closed." else "Agent connection closed:\n$stderrTail",
        )
        turns.entries.toList().forEach { (id, turn) ->
            if (turns.remove(id, turn)) {
                turn.done.completeExceptionally(cause)
            }
        }
        inner.onClosed(stderrTail)
    }

    companion object {
        fun initializeParams(clientName: String, clientVersion: String): JsonObject {
            val clientInfo = JsonObject().apply {
                addProperty("name", clientName)
                addProperty("version", clientVersion)
            }
            val elicitation = JsonObject().apply {
                add("form", JsonObject())
                add("url", JsonObject())
            }
            val sessionCaps = JsonObject().apply {
                add("promptSuggestions", JsonObject())
                addProperty("booleanConfig", true)
                add("configOptions", JsonObject().apply { add("boolean", JsonObject()) })
                add("notices", JsonObject())
                add("compaction", JsonObject())
            }
            val v1Caps = JsonObject().apply {
                add("fs", JsonObject().apply {
                    addProperty("readTextFile", false)
                    addProperty("writeTextFile", false)
                })
                addProperty("terminal", false)
                add("subagents", JsonObject())
                add("elicitation", elicitation.deepCopy())
                add("session", sessionCaps.deepCopy())
                add("_meta", JsonObject().apply {
                    addProperty("parameterizedModelPicker", true)
                    add("subagents", JsonObject())
                })
            }
            val v2Caps = JsonObject().apply {
                add("auth", JsonObject().apply { add("terminal", JsonObject()) })
                add("elicitation", elicitation.deepCopy())
                add("session", sessionCaps.deepCopy())
                add("_meta", JsonObject().apply {
                    addProperty("parameterizedModelPicker", true)
                })
            }
            return JsonObject().apply {
                addProperty("protocolVersion", 2)
                add("info", clientInfo.deepCopy())
                add("capabilities", v2Caps)
                add("clientCapabilities", v1Caps)
                add("clientInfo", clientInfo)
            }
        }

        internal fun v1PermissionRequest(params: JsonObject): JsonObject {
            val out = params.deepCopy()
            val subject = params.obj("subject")
            val tool = if (subject?.str("type") == "tool_call") {
                subject.obj("toolCall")?.deepCopy() ?: JsonObject()
            } else {
                JsonObject().apply {
                    subject?.get("toolCallId")?.let { add("toolCallId", it.deepCopy()) }
                    addProperty("kind", "execute")
                }
            }
            val contentArr = tool.arr("content")
            if (contentArr != null) {
                tool.add("content", AcpNormalizer.v1Content(contentArr.toList()) { null })
            }
            val title = params.str("title")
            if (!title.isNullOrBlank()) {
                tool.addProperty("title", title)
            }
            out.add("toolCall", tool)
            return out
        }
    }
}
