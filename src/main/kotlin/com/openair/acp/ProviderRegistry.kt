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
            command = "npx",
            args = listOf("-y", "@agentclientprotocol/claude-agent-acp@0.97.0"),
            loginHint = "Run `claude auth login` in a terminal.",
            loginCommand = listOf("claude", "auth", "login"),
        ),
        ProviderSpec(
            id = "codex-acp",
            name = "Codex",
            command = "npx",
            args = listOf("-y", "@agentclientprotocol/codex-acp@2.3.0"),
            loginHint = "Run `codex login` in a terminal.",
            loginCommand = listOf("codex", "login"),
        ),
        ProviderSpec(
            id = "antigravity-acp",
            name = "AGY",
            command = "agy",
            args = listOf("acp"),
            loginHint = "Run `agy login` in a terminal.",
            loginCommand = listOf("agy", "login"),
        ),
    )

    fun listSpecs(): List<ProviderSpec> {
        val fileOverrides = loadOverrides()
        val settingsState = OpenAirSettings.instanceOrNull()?.state
        return builtins.map { base ->
            var cmd = base.command
            var args = base.args
            var env = base.env

            fileOverrides[base.id]?.let { ov ->
                ov.command?.takeIf { it.isNotBlank() }?.let { cmd = it }
                args = (ov.args ?: args) + ov.extraArgs.orEmpty()
                env = env + ov.env.orEmpty()
            }

            settingsState?.providers?.get(base.id)?.let { ui ->
                ui.customExecutable.trim().takeIf { it.isNotEmpty() }?.let {
                    cmd = it
                    // Custom direct binary usually still needs default args unless empty; keep base args.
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

            base.copy(command = cmd, args = args, env = env)
        }
    }

    fun findSpec(id: String): ProviderSpec? = listSpecs().firstOrNull { it.id == id }

    fun isInstalled(spec: ProviderSpec): Boolean =
        ShellEnvResolver.findExecutable(spec.command, spec.env) != null

    fun resolveCommandLine(spec: ProviderSpec): List<String> {
        val resolved = ShellEnvResolver.findExecutable(spec.command, spec.env)
            ?: throw IllegalStateException(
                "Command '${spec.command}' not found on PATH. Please install ${spec.name} or configure a custom path. ${spec.loginHint}",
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
