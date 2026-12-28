package com.openair.session

import com.google.gson.Gson
import com.intellij.openapi.application.PathManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Persists tasks under `<systemPath>/openair/<projectHash>/tasks/<taskId>.json`
 * so the user's git working tree is never polluted.
 */
class TaskStore(projectPath: String) {
    private val gson = Gson()
    private val tasksDir: Path = run {
        val hash = sha256Short(projectPath.ifBlank { "default" })
        Path.of(PathManager.getSystemPath(), "openair", hash, "tasks")
    }

    fun loadAll(): List<SavedTask> {
        if (!Files.isDirectory(tasksDir)) return emptyList()
        val result = mutableListOf<SavedTask>()
        Files.list(tasksDir).use { stream ->
            for (path in stream) {
                if (!path.fileName.toString().endsWith(".json")) continue
                try {
                    val saved = gson.fromJson(Files.readString(path), SavedTask::class.java) ?: continue
                    val normalizedTask = if (saved.task.status.isBusy()) {
                        saved.task.copy(status = AgentStatus.READY)
                    } else {
                        saved.task
                    }
                    val normalizedEntries = saved.entries.map { entry ->
                        if ((entry.type == "permission" || entry.type == "elicitation") && entry.chosen == null) {
                            entry.copy(chosen = "Cancelled")
                        } else {
                            entry
                        }
                    }
                    result.add(SavedTask(normalizedTask, normalizedEntries, saved.subagents.orEmpty()))
                } catch (_: Exception) {
                    // Skip corrupted task files gracefully.
                }
            }
        }
        return result.sortedByDescending { it.task.updatedMs }
    }

    fun save(
        task: AgentTask,
        entries: List<AgentEntry>,
        subagents: Map<String, List<AgentEntry>> = emptyMap(),
    ) {
        try {
            Files.createDirectories(tasksDir)
            val target = tasksDir.resolve("${safeId(task.id)}.json")
            val tmp = tasksDir.resolve("${safeId(task.id)}.json.tmp")
            val payload = gson.toJson(SavedTask(task, entries, subagents.takeIf { it.isNotEmpty() }))
            Files.writeString(tmp, payload)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            try {
                val target = tasksDir.resolve("${safeId(task.id)}.json")
                val tmp = tasksDir.resolve("${safeId(task.id)}.json.tmp")
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
            }
        }
    }

    fun delete(taskId: String) {
        try {
            Files.deleteIfExists(tasksDir.resolve("${safeId(taskId)}.json"))
        } catch (_: Exception) {
        }
    }

    private fun safeId(id: String): String = id.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
