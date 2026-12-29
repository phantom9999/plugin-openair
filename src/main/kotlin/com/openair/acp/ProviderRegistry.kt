package com.openair.acp

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.intellij.openapi.application.ApplicationManager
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
    val hidden: Boolean = false,
    val hasFileOverride: Boolean = false,
    val description: String = "",
) {
    fun displayCommand(): String = (listOf(command) + args).joinToString(" ") { formatArg(it) }
    fun loginCommandString(): String = loginCommand.joinToString(" ")

    private fun formatArg(arg: String): String = ProviderRegistry.formatCommandArg(arg)
}

private data class ProviderOverride(
    val command: String? = null,
    val args: List<String>? = null,
    val extraArgs: List<String>? = null,
    val env: Map<String, String>? = null,
)

/**
 * Built-in ACP harness registry for Claude Code, Codex, and Google Antigravity.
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
            installHint = "Install with `npm i -g @agentclientprotocol/claude-agent-acp` (or set Custom executable in Settings > Tools > OpenAir > 编程智能体).",
            description = "Anthropic's AI coding agent",
        ),
        ProviderSpec(
            id = "codex-acp",
            name = "Codex",
            command = "codex-acp",
            args = emptyList(),
            loginHint = "Run `codex login` in a terminal.",
            loginCommand = listOf("codex", "login"),
            commandAliases = emptyList(),
            installHint = "Install with `npm i -g @agentclientprotocol/codex-acp` (or set Custom executable in Settings > Tools > OpenAir > 编程智能体).",
            description = "OpenAI's coding agent",
        ),
        ProviderSpec(
            id = "antigravity-acp",
            name = "Google Antigravity",
            command = "agy",
            args = listOf("acp"),
            loginHint = "Run `agy login` in a terminal.",
            loginCommand = listOf("agy", "login"),
            commandAliases = listOf("antigravity"),
            installHint = "Install Google Antigravity CLI (`agy`) or set Custom executable in Settings > Tools > OpenAir > 编程智能体.",
            description = "Google's AI coding agent",
        ),
    )

    fun builtinSpecs(): List<ProviderSpec> = builtins

    fun builtinSpec(id: String): ProviderSpec? = builtins.firstOrNull { it.id == id }

    fun listSpecs(): List<ProviderSpec> {
        val fileOverrides = loadOverrides()
        val settingsState = OpenAirSettings.instanceOrNull()?.state
        return builtins.map { base ->
            applyOverrides(
                base = base,
                fileOverride = fileOverrides[base.id],
                uiOverride = settingsState?.providers?.get(base.id),
                hasFileOverride = fileOverrides.containsKey(base.id),
                defaultOverridden = false,
            )
        }
    }

    private fun applyOverrides(
        base: ProviderSpec,
        fileOverride: ProviderOverride?,
        uiOverride: OpenAirSettings.ProviderOverrideState?,
        hasFileOverride: Boolean,
        defaultOverridden: Boolean,
    ): ProviderSpec {
        var cmd = base.command
        var args = base.args
        var env = base.env
        var overridden = defaultOverridden
        var hidden = base.hidden

        fileOverride?.let { ov ->
            ov.command?.takeIf { it.isNotBlank() }?.let {
                cmd = it
                overridden = true
            }
            args = (ov.args ?: args) + ov.extraArgs.orEmpty()
            env = env + ov.env.orEmpty()
        }

        uiOverride?.let { ui ->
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
            hidden = ui.hidden || hidden
        }

        return base.copy(
            command = cmd,
            args = args,
            env = env,
            commandOverridden = overridden,
            hidden = hidden,
            hasFileOverride = hasFileOverride,
        )
    }

    fun findSpec(id: String): ProviderSpec? = listSpecs().firstOrNull { it.id == id }

    fun findInstalledExecutable(spec: ProviderSpec): String? {
        val candidates = if (spec.commandOverridden) {
            listOf(spec.command)
        } else {
            listOf(spec.command) + spec.commandAliases
        }
        val fromPath = candidates.firstNotNullOfOrNull { ShellEnvResolver.findExecutable(it, spec.env) }
        if (fromPath != null || spec.commandOverridden) return fromPath
        return AgentInstaller.findManagedInstall(spec.id)?.executable
    }

    fun isInstalled(spec: ProviderSpec): Boolean = findInstalledExecutable(spec) != null

    fun resolveCommandLine(spec: ProviderSpec): List<String> {
        val candidates = if (spec.commandOverridden) {
            listOf(spec.command)
        } else {
            listOf(spec.command) + spec.commandAliases
        }
        val fromPath = candidates.firstNotNullOfOrNull { ShellEnvResolver.findExecutable(it, spec.env) }
        if (fromPath != null) {
            return listOf(fromPath) + spec.args
        }
        if (!spec.commandOverridden) {
            val managed = AgentInstaller.findManagedInstall(spec.id)
            if (managed != null) {
                val baseArgs = builtinSpec(spec.id)?.args.orEmpty()
                val extraArgs = if (baseArgs.isNotEmpty() && spec.args.take(baseArgs.size) == baseArgs) {
                    spec.args.drop(baseArgs.size)
                } else {
                    emptyList()
                }
                val args = if (managed.args.isNotEmpty()) {
                    managed.args + extraArgs
                } else {
                    spec.args
                }
                return listOf(managed.executable) + args
            }
        }
        throw IllegalStateException(
            "Command '${spec.command}' not found on PATH. ${spec.installHint.ifBlank { "Please install ${spec.name} or configure a custom path." }} ${spec.loginHint}",
        )
    }

    fun formatCommandArg(arg: String): String {
        if (arg.isEmpty()) return "\"\""
        val needsQuotes = arg.any { it.isWhitespace() || it == '"' || it == '\'' }
        if (!needsQuotes) return arg
        return "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    fun effectiveCommandPreview(
        baseCommand: String,
        baseArgs: List<String>,
        customExecutable: String,
        extraArgs: String,
        resolvedExecutable: String? = null,
    ): String {
        val exe = resolvedExecutable?.takeIf { it.isNotBlank() }
            ?: customExecutable.trim().ifEmpty { baseCommand.trim() }
        val all = buildList {
            if (exe.isNotEmpty()) add(exe)
            addAll(baseArgs)
            addAll(OpenAirSettings.parseArgs(extraArgs))
        }
        return all.joinToString(" ") { formatCommandArg(it) }
    }

    fun configFile(): Path = PathManager.getConfigDir().resolve("openair/providers.json")

    private fun loadOverrides(): Map<String, ProviderOverride> {
        if (ApplicationManager.getApplication() == null) return emptyMap()
        return try {
            val file = configFile()
            if (!Files.exists(file)) return emptyMap()
            val text = Files.readString(file)
            val type = object : TypeToken<Map<String, ProviderOverride>>() {}.type
            gson.fromJson<Map<String, ProviderOverride>>(text, type) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
