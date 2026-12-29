package com.openair.acp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.openair.session.AgentConfigOption
import com.openair.session.AgentPromptPayload
import com.openair.settings.OpenAirSettings
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

interface AcpEventListener {
    fun onSessionUpdate(sessionId: String, update: JsonObject)
    fun onPermissionRequest(sessionId: String, params: JsonObject): JsonObject
    fun onElicitationRequest(sessionId: String, params: JsonObject): JsonObject = JsonObject().apply {
        addProperty("action", "cancel")
    }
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
        val mcpServers = if (ephemeral) {
            JsonArray()
        } else {
            val state = OpenAirSettings.instanceOrNull()?.state
            val raw = state?.mcpServersJson.orEmpty()
            val disabled = state?.disabledMcpServers?.toSet().orEmpty()
            OpenAirSettings.parseMcpServers(
                rawJson = raw,
                allowStdio = negotiated.supportsMcpStdio,
                allowHttp = negotiated.supportsMcpHttp,
                disabledNames = disabled,
            )
        }
        val params = JsonObject().apply {
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
            add("mcpServers", mcpServers)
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
        val state = OpenAirSettings.instanceOrNull()?.state
        val raw = state?.mcpServersJson.orEmpty()
        val disabled = state?.disabledMcpServers?.toSet().orEmpty()
        val mcpServers = OpenAirSettings.parseMcpServers(
            rawJson = raw,
            allowStdio = negotiated.supportsMcpStdio,
            allowHttp = negotiated.supportsMcpHttp,
            disabledNames = disabled,
        )
        val params = JsonObject().apply {
            addProperty("sessionId", sessionId)
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
            add("mcpServers", mcpServers)
        }
        return dialect.request("session/load", params)
    }

    fun forkSession(sessionId: String, cwd: Path): CompletableFuture<JsonObject> {
        val params = JsonObject().apply {
            addProperty("sessionId", sessionId)
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
        }
        return dialect.request("session/fork", params)
    }

    fun listSessions(cwd: Path): CompletableFuture<JsonObject> {
        val params = JsonObject().apply {
            addProperty("cwd", cwd.toAbsolutePath().normalize().toString())
        }
        return dialect.request("session/list", params)
    }

    fun prompt(sessionId: String, text: String): CompletableFuture<JsonObject> =
        prompt(sessionId, AgentPromptPayload(text = text), null)

    fun prompt(sessionId: String, payload: AgentPromptPayload, cwd: Path?): CompletableFuture<JsonObject> {
        val blocks = JsonArray()
        blocks.add(JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", payload.text)
        })

        for (rawFile in payload.files.distinct()) {
            val clean = rawFile.substringBefore('#').trim()
            if (clean.isEmpty()) continue
            val resolved = resolveFile(clean, cwd)
            if (resolved != null && Files.isRegularFile(resolved)) {
                val size = runCatching { Files.size(resolved) }.getOrDefault(0L)
                val uri = resolved.toUri().toString()
                val mime = guessMimeType(resolved.fileName.toString())
                if (negotiated.supportsEmbeddedContext && size in 0..MAX_EMBED_BYTES && isTextMime(mime)) {
                    val content = runCatching { Files.readString(resolved, Charsets.UTF_8) }.getOrNull()
                    if (content != null && !content.contains('\u0000')) {
                        blocks.add(JsonObject().apply {
                            addProperty("type", "resource")
                            add("resource", JsonObject().apply {
                                addProperty("uri", uri)
                                addProperty("mimeType", mime)
                                addProperty("text", content)
                            })
                        })
                        continue
                    }
                }
                blocks.add(JsonObject().apply {
                    addProperty("type", "resource_link")
                    addProperty("uri", uri)
                    addProperty("name", resolved.fileName.toString())
                    addProperty("mimeType", mime)
                    addProperty("size", size)
                })
            }
        }

        if (negotiated.supportsImage) {
            for (img in payload.images) {
                if (img.data.isBlank()) continue
                blocks.add(JsonObject().apply {
                    addProperty("type", "image")
                    addProperty("mimeType", img.mimeType.ifBlank { "image/png" })
                    addProperty("data", img.data)
                })
            }
        }

        val params = JsonObject().apply {
            addProperty("sessionId", sessionId)
            add("prompt", blocks)
        }
        return dialect.request("session/prompt", params)
    }

    private fun resolveFile(raw: String, cwd: Path?): Path? = try {
        val p = Path.of(raw)
        if (p.isAbsolute) p.normalize() else cwd?.resolve(p)?.normalize()
    } catch (_: Exception) {
        null
    }

    private fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "c", "h" -> "text/x-c"
        "cc", "cpp", "cxx", "hh", "hpp", "hxx" -> "text/x-c++"
        "cmake", "txt", "log" -> "text/plain"
        "md" -> "text/markdown"
        "json" -> "application/json"
        "yaml", "yml" -> "application/yaml"
        "toml" -> "application/toml"
        "xml", "html" -> "text/xml"
        "py" -> "text/x-python"
        "js", "mjs" -> "text/javascript"
        "ts", "tsx" -> "text/typescript"
        "kt" -> "text/x-kotlin"
        "java" -> "text/x-java-source"
        "rs" -> "text/x-rust"
        "go" -> "text/x-go"
        "sh", "zsh" -> "text/x-shellscript"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        else -> "text/plain"
    }

    private fun isTextMime(mime: String): Boolean =
        mime.startsWith("text/") || mime in setOf("application/json", "application/yaml", "application/toml")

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
        private const val INIT_TIMEOUT_SECONDS = 90L
        private const val MAX_EMBED_BYTES = 32L * 1024L

        fun connect(
            spec: ProviderSpec,
            cwd: Path,
            listener: AcpEventListener,
        ): AcpClient {
            val commandLine = ProviderRegistry.resolveCommandLine(spec)
            val env = ShellEnvResolver.mergedEnv(spec.env).toMutableMap()
            val exeName = Path.of(commandLine.first()).fileName?.toString()?.lowercase()
            if ((exeName == "npx" || exeName == "npx.cmd") &&
                env.keys.none { it.equals("npm_config_cache", ignoreCase = true) } &&
                ApplicationManager.getApplication() != null
            ) {
                runCatching {
                    val cacheDir = Path.of(PathManager.getSystemPath(), "openair", "npm-cache")
                    Files.createDirectories(cacheDir)
                    env["npm_config_cache"] = cacheDir.toString()
                }
            }
            val rpcHandler = object : RpcHandler {
                override fun onNotification(method: String, params: JsonObject) {
                    if (method != "session/update") return
                    val sessionId = params.str("sessionId") ?: return
                    val update = params.obj("update") ?: return
                    listener.onSessionUpdate(sessionId, update)
                }

                override fun onRequest(method: String, params: JsonObject): JsonElement {
                    val sessionId = params.str("sessionId") ?: ""
                    return when (method) {
                        "session/request_permission" -> listener.onPermissionRequest(sessionId, params)
                        "elicitation/create" -> listener.onElicitationRequest(sessionId, params)
                        else -> throw JsonRpcException(
                            JsonRpcException.METHOD_NOT_FOUND,
                            "Unsupported client request: $method",
                        )
                    }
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
