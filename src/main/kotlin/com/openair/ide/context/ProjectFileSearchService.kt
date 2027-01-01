package com.openair.ide.context

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import java.nio.file.Path
import java.util.concurrent.Callable

data class ProjectFileMatch(
    val path: String,
    val name: String,
)

/**
 * Fast, cached project file search backed by IntelliJ's ProjectFileIndex for `@` mentions.
 */
@Service(Service.Level.PROJECT)
class ProjectFileSearchService(private val project: Project) {
    @Volatile
    private var cachedFiles: List<ProjectFileMatch> = emptyList()

    @Volatile
    private var cachedAtMs: Long = 0L

    fun searchFiles(query: String, limit: Int = 30): List<ProjectFileMatch> {
        val files = loadFiles()
        val q = query.trim().lowercase().replace('\\', '/')
        if (q.isEmpty()) {
            return files.take(limit)
        }
        val nameMatches = mutableListOf<ProjectFileMatch>()
        val pathMatches = mutableListOf<ProjectFileMatch>()
        for (f in files) {
            val lowerName = f.name.lowercase()
            val lowerPath = f.path.lowercase()
            when {
                lowerName.contains(q) -> nameMatches.add(f)
                lowerPath.contains(q) -> pathMatches.add(f)
            }
        }
        return (nameMatches.sortedBy { it.path.length } + pathMatches.sortedBy { it.path.length })
            .take(limit)
    }

    private fun loadFiles(): List<ProjectFileMatch> {
        val now = System.currentTimeMillis()
        val existing = cachedFiles
        if (existing.isNotEmpty() && now - cachedAtMs < CACHE_TTL_MS) {
            return existing
        }
        val basePath = project.basePath?.let { Path.of(it).normalize() } ?: return emptyList()
        if (project.isDisposed) return emptyList()
        val collected = ReadAction.nonBlocking(Callable {
            val result = mutableListOf<ProjectFileMatch>()
            val index = ProjectFileIndex.getInstance(project)
            index.iterateContent { vf ->
                ProgressManager.checkCanceled()
                if (result.size >= MAX_FILES) return@iterateContent false
                if (!vf.isDirectory && vf.isInLocalFileSystem) {
                    val filePath = runCatching { Path.of(vf.path).normalize() }.getOrNull()
                    if (filePath != null && filePath.startsWith(basePath)) {
                        val rel = basePath.relativize(filePath).toString().replace('\\', '/')
                        if (rel.isNotEmpty() && !rel.startsWith(".git/")) {
                            result.add(ProjectFileMatch(path = rel, name = vf.name))
                        }
                    }
                }
                true
            }
            result
        }).expireWhen { project.isDisposed }.executeSynchronously()
        val sorted = collected.sortedBy { it.path }
        cachedFiles = sorted
        cachedAtMs = now
        return sorted
    }

    companion object {
        private const val CACHE_TTL_MS = 10_000L
        private const val MAX_FILES = 20_000
    }
}
