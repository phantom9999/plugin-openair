package com.openair.acp

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Resolves and caches the user's login shell environment so GUI-launched CLion
 * can locate `node`, `npx`, `agy`, `claude`, `codex`, etc.
 */
object ShellEnvResolver {
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    @Volatile
    private var cachedEnv: Map<String, String>? = null

    fun loginEnv(): Map<String, String> {
        cachedEnv?.let { return it }
        synchronized(this) {
            cachedEnv?.let { return it }
            val resolved = if (isWindows) {
                System.getenv().toMap()
            } else {
                probeUnixLoginShell() ?: fallbackUnixEnv()
            }
            cachedEnv = resolved
            return resolved
        }
    }

    fun refresh() {
        synchronized(this) {
            cachedEnv = null
        }
    }

    fun mergedEnv(overrides: Map<String, String> = emptyMap()): Map<String, String> {
        val result = LinkedHashMap<String, String>(loginEnv())
        for ((k, v) in overrides) {
            result[k] = expandHome(v)
        }
        return result
    }

    fun expandHome(path: String): String {
        val home = System.getProperty("user.home") ?: return path
        return when {
            path == "~" -> home
            path.startsWith("~/") -> home + path.substring(1)
            else -> path
        }
    }

    fun findExecutable(command: String, extraEnv: Map<String, String> = emptyMap()): String? {
        val expanded = expandHome(command.trim())
        if (expanded.isEmpty()) return null

        val direct = File(expanded)
        if (direct.isAbsolute || expanded.contains('/') || (isWindows && expanded.contains('\\'))) {
            return direct.takeIf { it.isFile && (isWindows || it.canExecute()) }?.absolutePath
        }

        val env = mergedEnv(extraEnv)
        val pathVar = env.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value ?: ""
        val dirs = pathVar.split(File.pathSeparator).filter { it.isNotBlank() }
        val extensions = if (isWindows) {
            val pathext = env.entries.firstOrNull { it.key.equals("PATHEXT", ignoreCase = true) }?.value
                ?: ".COM;.EXE;.BAT;.CMD"
            listOf("") + pathext.split(';').filter { it.isNotBlank() }
        } else {
            listOf("")
        }

        for (dir in dirs) {
            for (ext in extensions) {
                val candidate = File(dir, expanded + ext)
                if (candidate.isFile && (isWindows || candidate.canExecute())) {
                    return candidate.absolutePath
                }
            }
        }
        return null
    }

    private fun probeUnixLoginShell(): Map<String, String>? {
        val shell = System.getenv("SHELL")?.takeIf { it.isNotBlank() && File(it).canExecute() }
            ?: listOf("/bin/zsh", "/bin/bash", "/bin/sh").firstOrNull { File(it).canExecute() }
            ?: return null
        val args = if (shell.endsWith("zsh")) {
            listOf(shell, "-ilc", "env -0")
        } else {
            listOf(shell, "-lc", "env -0")
        }
        return try {
            val proc = ProcessBuilder(args)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val bytes = proc.inputStream.use { it.readBytes() }
            if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() != 0 || bytes.isEmpty()) return null
            val parsed = parseNullSeparatedEnv(bytes)
            if (parsed.isEmpty()) null else ensureCommonPaths(parsed)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseNullSeparatedEnv(bytes: ByteArray): Map<String, String> {
        val text = String(bytes, Charsets.UTF_8)
        val map = LinkedHashMap<String, String>(System.getenv())
        for (entry in text.split('\u0000')) {
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val key = entry.substring(0, eq)
                val value = entry.substring(eq + 1)
                if (key.all { it.isLetterOrDigit() || it == '_' }) {
                    map[key] = value
                }
            }
        }
        return map
    }

    private fun fallbackUnixEnv(): Map<String, String> = ensureCommonPaths(System.getenv().toMap())

    private fun ensureCommonPaths(base: Map<String, String>): Map<String, String> {
        val map = LinkedHashMap(base)
        val home = System.getProperty("user.home") ?: ""
        val extras = buildList {
            add("/opt/homebrew/bin")
            add("/opt/homebrew/sbin")
            add("/usr/local/bin")
            if (home.isNotBlank()) {
                add("$home/.local/bin")
                add("$home/.npm-global/bin")
                add("$home/.nvm/current/bin")
                add("$home/.volta/bin")
                add("$home/Library/pnpm")
                add("$home/.local/share/pnpm")
                add("$home/.bun/bin")
                add("$home/.cargo/bin")
                add("$home/.yarn/bin")
            }
        }
        val current = map["PATH"].orEmpty()
        val parts = current.split(':').filter { it.isNotBlank() }.toMutableList()
        for (dir in extras) {
            if (dir !in parts && File(dir).isDirectory) {
                parts.add(dir)
            }
        }
        map["PATH"] = parts.joinToString(":")
        return map
    }
}
