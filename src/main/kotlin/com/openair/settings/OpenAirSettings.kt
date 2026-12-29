package com.openair.settings

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.util.Disposer
import com.openair.ide.bridge.UiSettings
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

@Service(Service.Level.APP)
@State(name = "OpenAirSettings", storages = [Storage("openair.xml")])
class OpenAirSettings : PersistentStateComponent<OpenAirSettings.State> {

    data class ProviderOverrideState(
        var customExecutable: String = "",
        var extraArgs: String = "",
        var envText: String = "",
        var hidden: Boolean = false,
        var defaultOptions: MutableMap<String, String> = linkedMapOf(),
    )

    data class CustomProviderState(
        var id: String = "",
        var name: String = "",
        var command: String = "",
        var args: String = "",
        var envText: String = "",
        var loginHint: String = "",
        var hidden: Boolean = false,
        var defaultOptions: MutableMap<String, String> = linkedMapOf(),
    )

    data class SwarmMachineState(
        var id: String = "local",
        var label: String = "本机",
        var handle: String = "this-computer",
        var enabled: Boolean = true,
        var parallel: Int = 4,
        var remoteRepoPath: String = "",
        var excludedAgents: MutableList<String> = mutableListOf(),
    )

    data class SwarmState(
        var machines: MutableList<SwarmMachineState> = mutableListOf(),
        var memberModels: MutableMap<String, String> = linkedMapOf(),
        var memberEfforts: MutableMap<String, String> = linkedMapOf(),
    )

    data class AgentPluginEntryState(
        var enabled: Boolean = true,
        var approved: Boolean = false,
    )

    data class AgentPluginsState(
        var entries: MutableMap<String, AgentPluginEntryState> = linkedMapOf(),
        var marketplaces: MutableList<String> = mutableListOf(),
    )

    data class ObservabilityState(
        var enabled: Boolean = true,
        var deadWeightMinSessions: Int = 3,
        var otlpEndpoint: String = "",
    )

    data class State(
        var providers: MutableMap<String, ProviderOverrideState> = linkedMapOf(),
        var defaultApprovalMode: String = APPROVAL_ASK,
        var idleReleaseMinutes: Int = 5,
        var mcpServersJson: String = "",
        // General / Sending & Conversation
        var sendWith: String = SEND_ENTER,
        var toolCallsDisplay: String = TOOL_CALLS_GROUPED,
        var thinkingDisplay: String = THINKING_AUTO,
        var expandToolOutput: Boolean = false,
        var fitWindowWidth: Boolean = false,
        var showContextUsage: Boolean = true,
        var showCost: Boolean = false,
        // Permissions command rules
        var allowedCommands: MutableList<String> = mutableListOf(),
        var blockedCommands: MutableList<String> = mutableListOf(),
        // Custom ACP agents
        var customProviders: MutableList<CustomProviderState> = mutableListOf(),
        // MCP disabled server names (keeps config inside mcpServersJson)
        var disabledMcpServers: MutableList<String> = mutableListOf(),
        // Swarm settings
        var swarm: SwarmState = SwarmState(),
        // Agent Plugins settings
        var agentPlugins: AgentPluginsState = AgentPluginsState(),
        // Observability settings
        var observability: ObservabilityState = ObservabilityState(),
    )

    private var state: State = State()

    override fun getState(): State = state

    override fun loadState(newState: State) {
        state = newState
    }

    fun providerOverride(id: String): ProviderOverrideState =
        state.providers.getOrPut(id) { ProviderOverrideState() }

    companion object {
        const val APPROVAL_ASK = "ask"
        const val APPROVAL_BYPASS = "bypass"

        const val SEND_ENTER = "enter"
        const val SEND_MOD_ENTER = "mod-enter"

        const val TOOL_CALLS_GROUPED = "grouped"
        const val TOOL_CALLS_EXPANDED = "expanded"

        const val THINKING_AUTO = "auto"
        const val THINKING_EXPANDED = "expanded"
        const val THINKING_HIDDEN = "hidden"

        private val changeListeners = CopyOnWriteArrayList<() -> Unit>()

        fun instanceOrNull(): OpenAirSettings? =
            ApplicationManager.getApplication()?.getService(OpenAirSettings::class.java)

        fun addChangeListener(disposable: Disposable, listener: () -> Unit) {
            changeListeners.add(listener)
            Disposer.register(disposable) {
                changeListeners.remove(listener)
            }
        }

        fun notifyChanged() {
            for (listener in changeListeners) {
                runCatching { listener() }
            }
        }

        fun currentUiSettings(): UiSettings {
            val s = instanceOrNull()?.state ?: return UiSettings()
            val sendWith = if (s.sendWith == SEND_MOD_ENTER) SEND_MOD_ENTER else SEND_ENTER
            val toolCalls = if (s.toolCallsDisplay == TOOL_CALLS_EXPANDED) {
                TOOL_CALLS_EXPANDED
            } else {
                TOOL_CALLS_GROUPED
            }
            val thinking = when (s.thinkingDisplay) {
                THINKING_EXPANDED -> THINKING_EXPANDED
                THINKING_HIDDEN -> THINKING_HIDDEN
                else -> THINKING_AUTO
            }
            return UiSettings(
                sendWith = sendWith,
                toolCallsDisplay = toolCalls,
                thinkingDisplay = thinking,
                expandToolOutput = s.expandToolOutput,
                fitWindowWidth = s.fitWindowWidth,
                showContextUsage = s.showContextUsage,
                showCost = s.showCost,
            )
        }

        /**
         * Splits a command-line argument string supporting single/double quotes and backslash escapes.
         */
        fun parseArgs(raw: String): List<String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var inToken = false
            var quote: Char? = null
            var i = 0
            while (i < trimmed.length) {
                val ch = trimmed[i]
                when {
                    quote != null -> {
                        if (ch == quote) {
                            quote = null
                        } else if (ch == '\\' && quote == '"' && i + 1 < trimmed.length) {
                            i++
                            current.append(trimmed[i])
                        } else {
                            current.append(ch)
                        }
                    }
                    ch == '"' || ch == '\'' -> {
                        quote = ch
                        inToken = true
                    }
                    ch == '\\' && i + 1 < trimmed.length -> {
                        i++
                        current.append(trimmed[i])
                        inToken = true
                    }
                    ch.isWhitespace() -> {
                        if (inToken) {
                            out.add(current.toString())
                            current.setLength(0)
                            inToken = false
                        }
                    }
                    else -> {
                        current.append(ch)
                        inToken = true
                    }
                }
                i++
            }
            if (inToken) out.add(current.toString())
            return out
        }

        /**
         * Parses `KEY=VALUE` entries separated by newlines or unquoted semicolons.
         */
        fun parseEnv(raw: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val entries = mutableListOf<String>()
            val buf = StringBuilder()
            var quote: Char? = null
            for (ch in raw) {
                when {
                    quote != null -> {
                        if (ch == quote) quote = null
                        buf.append(ch)
                    }
                    ch == '"' || ch == '\'' -> {
                        quote = ch
                        buf.append(ch)
                    }
                    ch == '\n' || ch == '\r' || ch == ';' -> {
                        entries.add(buf.toString())
                        buf.setLength(0)
                    }
                    else -> buf.append(ch)
                }
            }
            if (buf.isNotEmpty()) entries.add(buf.toString())

            for (entry in entries) {
                val line = entry.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq).trim()
                if (key.isEmpty() || !key.all { it.isLetterOrDigit() || it == '_' }) continue
                var value = line.substring(eq + 1).trim()
                if (value.length >= 2 &&
                    ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith('\'') && value.endsWith('\'')))
                ) {
                    value = value.substring(1, value.length - 1)
                }
                out[key] = value
            }
            return out
        }

        /**
         * Parses MCP server config JSON into ACP `mcpServers` array format.
         * Accepts either `{ "mcpServers": { ... } }` or `{ "<name>": { ... } }`.
         */
        fun parseMcpServers(
            rawJson: String,
            allowStdio: Boolean = true,
            allowHttp: Boolean = true,
            disabledNames: Set<String> = emptySet(),
        ): JsonArray {
            val out = JsonArray()
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return out
            val root = runCatching { JsonParser.parseString(trimmed).asJsonObject }.getOrNull() ?: return out
            val serversObj = root.get("mcpServers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: root
            for ((name, el) in serversObj.entrySet()) {
                if (name in disabledNames) continue
                val cfg = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
                val url = cfg.get("url")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()
                val cmd = cfg.get("command")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()
                if (!url.isNullOrEmpty() && allowHttp) {
                    val serverType = cfg.get("type")?.takeIf(JsonElement::isJsonPrimitive)?.asString ?: "http"
                    out.add(JsonObject().apply {
                        addProperty("name", name)
                        addProperty("type", if (serverType == "sse") "sse" else "http")
                        addProperty("url", url)
                        add("headers", keyValueArray(cfg.get("headers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject))
                    })
                } else if (!cmd.isNullOrEmpty() && allowStdio) {
                    val args = JsonArray()
                    cfg.get("args")?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.forEach { a ->
                        if (a.isJsonPrimitive) args.add(a.asString)
                    }
                    out.add(JsonObject().apply {
                        addProperty("name", name)
                        addProperty("command", cmd)
                        add("args", args)
                        add("env", keyValueArray(cfg.get("env")?.takeIf(JsonElement::isJsonObject)?.asJsonObject))
                    })
                }
            }
            return out
        }

        fun validateMcpServersJson(rawJson: String): String? {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return null
            return try {
                val el = JsonParser.parseString(trimmed)
                if (!el.isJsonObject) return "Root JSON value must be an object."
                val root = el.asJsonObject
                val serversObj = root.get("mcpServers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: root
                for ((name, item) in serversObj.entrySet()) {
                    if (!item.isJsonObject) return "Server '$name' must be a JSON object."
                    val obj = item.asJsonObject
                    val hasCmd = obj.get("command")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.isNotBlank() == true
                    val hasUrl = obj.get("url")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.isNotBlank() == true
                    if (!hasCmd && !hasUrl) return "Server '$name' must define either 'command' or 'url'."
                }
                null
            } catch (e: Exception) {
                e.message ?: "Invalid JSON"
            }
        }

        fun validateOtlpEndpoint(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return "OTLP 端点格式无效，请输入有效的 http:// 或 https:// 地址。"
            val scheme = uri.scheme?.lowercase()
            if ((scheme != "http" && scheme != "https") || uri.host.isNullOrBlank()) {
                return "OTLP 端点必须是以 http:// 或 https:// 开头的有效地址。"
            }
            return null
        }

        private fun keyValueArray(obj: JsonObject?): JsonArray {
            val arr = JsonArray()
            if (obj == null) return arr
            for ((k, v) in obj.entrySet()) {
                if (v.isJsonPrimitive) {
                    arr.add(JsonObject().apply {
                        addProperty("name", k)
                        addProperty("value", v.asString)
                    })
                }
            }
            return arr
        }
    }
}
