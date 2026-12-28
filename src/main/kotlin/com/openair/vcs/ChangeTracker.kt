package com.openair.vcs

import com.openair.session.AgentChange
import com.openair.session.AgentEntry
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class BeforeSnapshot(
    val existed: Boolean,
    val content: String?,
    val tooLargeOrBinary: Boolean = false,
)

/**
 * Tracks files touched by a task's agent, records pre-edit snapshots for rollback/diff,
 * and aggregates line stats from tool diffs.
 */
class ChangeTracker {
    private val snapshots = ConcurrentHashMap<String, BeforeSnapshot>()

    fun recordBeforeIfAbsent(cwd: Path, rawPath: String) {
        val rel = toRelativePosix(cwd, rawPath) ?: return
        snapshots.computeIfAbsent(rel) { captureSnapshot(cwd.resolve(rel)) }
    }

    fun getSnapshot(cwd: Path, rawPath: String): BeforeSnapshot? {
        val rel = toRelativePosix(cwd, rawPath) ?: return null
        return snapshots[rel] ?: run {
            val fromGit = readFromGitHead(cwd, rel)
            if (fromGit != null) BeforeSnapshot(existed = true, content = fromGit) else null
        }
    }

    fun listChanges(cwd: Path, entries: List<AgentEntry>): List<AgentChange> {
        val stats = linkedMapOf<String, MutableStat>()

        for (entry in entries) {
            if (entry.type != "tool") continue
            val diffs = entry.diffs.orEmpty()
            for (d in diffs) {
                val rel = toRelativePosix(cwd, d.path) ?: continue
                val st = stats.getOrPut(rel) { MutableStat() }
                st.added += d.added
                st.removed += d.removed
                st.hasDiff = true
            }
            if (entry.kind in listOf("edit", "delete", "move")) {
                for (loc in entry.locations.orEmpty()) {
                    val rel = toRelativePosix(cwd, loc) ?: continue
                    stats.getOrPut(rel) { MutableStat() }
                }
            }
        }

        // Also include files captured by pre-edit snapshots if still differing or missing.
        for (rel in snapshots.keys) {
            stats.getOrPut(rel) { MutableStat() }
        }

        return stats.entries.mapNotNull { (rel, st) ->
            val snap = snapshots[rel]
            val currentFile = cwd.resolve(rel)
            val existsNow = Files.exists(currentFile)
            val status = when {
                snap != null && !snap.existed && existsNow -> "added"
                snap != null && snap.existed && !existsNow -> "deleted"
                !existsNow && st.hasDiff -> "deleted"
                else -> "modified"
            }
            // If we have a snapshot and the file content is unchanged since before, omit it.
            if (snap != null && !snap.tooLargeOrBinary && snap.existed && existsNow) {
                val nowContent = runCatching { Files.readString(currentFile, Charsets.UTF_8) }.getOrNull()
                if (nowContent != null && nowContent == snap.content && !st.hasDiff) {
                    return@mapNotNull null
                }
            }
            val canRollback = snap != null && !snap.tooLargeOrBinary
            AgentChange(
                path = rel,
                status = status,
                added = st.added,
                removed = st.removed,
                canRollback = canRollback,
            )
        }.sortedBy { it.path }
    }

    fun clearSnapshot(cwd: Path, rawPath: String) {
        val rel = toRelativePosix(cwd, rawPath) ?: return
        snapshots.remove(rel)
    }

    private class MutableStat(
        var added: Int = 0,
        var removed: Int = 0,
        var hasDiff: Boolean = false,
    )

    companion object {
        private const val MAX_SNAPSHOT_BYTES = 8L * 1024L * 1024L

        fun toRelativePosix(cwd: Path, rawPath: String): String? {
            val cleaned = rawPath.substringBefore('#').trim()
            if (cleaned.isEmpty()) return null
            return try {
                val base = cwd.toAbsolutePath().normalize()
                val target = Path.of(cleaned).let { if (it.isAbsolute) it.normalize() else base.resolve(it).normalize() }
                if (!target.startsWith(base)) return null
                base.relativize(target).toString().replace('\\', '/').takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        private fun captureSnapshot(file: Path): BeforeSnapshot {
            if (!Files.exists(file)) {
                return BeforeSnapshot(existed = false, content = null)
            }
            return try {
                val size = Files.size(file)
                if (size > MAX_SNAPSHOT_BYTES) {
                    return BeforeSnapshot(existed = true, content = null, tooLargeOrBinary = true)
                }
                val bytes = Files.readAllBytes(file)
                if (bytes.any { it == 0.toByte() }) {
                    return BeforeSnapshot(existed = true, content = null, tooLargeOrBinary = true)
                }
                BeforeSnapshot(existed = true, content = String(bytes, Charsets.UTF_8))
            } catch (_: Exception) {
                BeforeSnapshot(existed = true, content = null, tooLargeOrBinary = true)
            }
        }

        private fun readFromGitHead(cwd: Path, relPosix: String): String? = try {
            val proc = ProcessBuilder("git", "show", "HEAD:$relPosix")
                .directory(cwd.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val bytes = proc.inputStream.use { it.readBytes() }
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() != 0) null else String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
