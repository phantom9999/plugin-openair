package com.openair.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service(Service.Level.APP)
@State(name = "OpenAirSettings", storages = [Storage("openair.xml")])
class OpenAirSettings : PersistentStateComponent<OpenAirSettings.State> {

    data class ProviderOverrideState(
        var customExecutable: String = "",
        var extraArgs: String = "",
        var envText: String = "",
    )

    data class State(
        var providers: MutableMap<String, ProviderOverrideState> = linkedMapOf(),
        var defaultApprovalMode: String = APPROVAL_ASK,
        var idleReleaseMinutes: Int = 5,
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

        fun instanceOrNull(): OpenAirSettings? =
            ApplicationManager.getApplication()?.getService(OpenAirSettings::class.java)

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
    }
}
