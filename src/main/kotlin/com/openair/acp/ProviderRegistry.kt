package com.openair.acp

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.intellij.openapi.application.PathManager
import com.openair.settings.OpenAirSettings
import java.nio.file.Files
import java.nio.file.Path

data class ProviderSpec(
    val id: String,
    val name: String,
    val command: String,
    val args: List<String>,
    val env: Map<String, String> = emptyMap(),
    val loginHint: String,
    val loginCommand: List<String> = emptyList(),
    val commandAliases: List<String> = emptyList(),
    val installHint: String = "",
    val commandOverridden: Boolean = false,
) {
    fun displayCommand(): String = (listOf(command) + args).joinToString(" ")
    fun loginCommandString(): String = loginCommand.joinToString(" ")
}

private data class ProviderOverride(
    val command: String? = null,
    val args: List<String>? = null,
    val extraArgs: List<String>? = null,
    val env: Map<String, String>? = null,
)

/**
 * Built-in ACP harness registry for Claude Code, Codex, and AGY.
 * Supports user overrides from both `OpenAirSettings` and `<config>/openair/providers.json`.
 */
object ProviderRegistry {
    private val gson = Gson()

    private val builtins: List<ProviderSpec> = listOf(
        ProviderSpec(
            id = "claude-acp",
            name = "Claude Code",
            command = "claude-agent-acp",
            args = emptyList(),
            loginHint = "Run `claude auth login` in a terminal.",
            loginCommand = listOf("claude", "auth", "login"),
            commandAliases = listOf("claude-acp", "claude-code-acp"),
            installHint = "Install with `npm i -g @agentclientprotocol/claude-agent-acp` (or set Custom executable in Settings > Tools > OpenAir).",
        ),
        ProviderSpec(
            id = "codex-acp",
            name = "Codex",
            command = "codex-acp",
            args = emptyList(),
            loginHint = "Run `codex login` in a terminal.",
            loginCommand = listOf("codex", "login"),
            commandAliases = emptyList(),
            installHint = "Install with `npm i -g @agentclientprotocol/codex-acp` (or set Custom executable in Settings > Tools > OpenAir).",
        ),
        ProviderSpec(
            id = "antigravity-acp",
            name = "AGY",
            command = "agy",
            args = listOf("acp"),
            loginHint = "Run `agy login` in a terminal.",
            loginCommand = listOf("agy", "login"),
            commandAliases = listOf("antigravity"),
            installHint = "Install Google Antigravity CLI (`agy`) or set Custom executable in Settings > Tools > OpenAir.",
        ),
    )

    fun listSpecs(): List<ProviderSpec> {
        val fileOverrides = loadOverrides()
        val settingsState = OpenAirSettings.instanceOrNull()?.state
        return builtins.map { base ->
            var cmd = base.command
            var args = base.args
            var env = base.env
            var overridden = false

            fileOverrides[base.id]?.let { ov ->
                ov.command?.takeIf { it.isNotBlank() }?.let {
                    cmd = it
                    overridden = true
                }
                args = (ov.args ?: args) + ov.extraArgs.orEmpty()
                env = env + ov.env.orEmpty()
            }

            settingsState?.providers?.get(base.id)?.let { ui ->
                ui.customExecutable.trim().takeIf { it.isNotEmpty() }?.let {
                    cmd = it
                    overridden = true
                }
                val extra = OpenAirSettings.parseArgs(ui.extraArgs)
                if (extra.isNotEmpty()) {
                    args = args + extra
                }
                val uiEnv = OpenAirSettings.parseEnv(ui.envText)
                if (uiEnv.isNotEmpty()) {
                    env = env + uiEnv
                }
            }

            base.copy(command = cmd, args = args, env = env, commandOverridden = overridden)
        }
    }

    fun findSpec(id: String): ProviderSpec? = listSpecs().firstOrNull { it.id == id }

    fun findInstalledExecutable(spec: ProviderSpec): String? {
        val candidates = if (spec.commandOverridden) {
            listOf(spec.command)
        } else {
            listOf(spec.command) + spec.commandAliases
        }
        return candidates.firstNotNullOfOrNull { ShellEnvResolver.findExecutable(it, spec.env) }
    }

    fun isInstalled(spec: ProviderSpec): Boolean = findInstalledExecutable(spec) != null

    fun resolveCommandLine(spec: ProviderSpec): List<String> {
        val resolved = findInstalledExecutable(spec)
            ?: throw IllegalStateException(
                "Command '${spec.command}' not found on PATH. ${spec.installHint.ifBlank { "Please install ${spec.name} or configure a custom path." }} ${spec.loginHint}",
            )
        return listOf(resolved) + spec.args
    }

    fun configFile(): Path = PathManager.getConfigDir().resolve("openair/providers.json")

    private fun loadOverrides(): Map<String, ProviderOverride> = try {
        val file = configFile()
        if (!Files.exists(file)) return emptyMap()
        val text = Files.readString(file)
        val type = object : TypeToken<Map<String, ProviderOverride>>() {}.type
        gson.fromJson<Map<String, ProviderOverride>>(text, type) ?: emptyMap()
    } catch (_: Exception) {
        emptyMap()
    }
}
