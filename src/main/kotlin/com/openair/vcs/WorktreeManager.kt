package com.openair.vcs

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.vfs.VirtualFileManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

data class GitRepoInfo(
    val isGit: Boolean,
    val currentBranch: String? = null,
    val branches: List<String> = emptyList(),
)

data class WorktreeCreated(
    val path: Path,
    val branch: String,
    val baseBranch: String?,
)

object WorktreeManager {
    fun inspectRepo(projectRoot: Path): GitRepoInfo {
        val inside = runGit(projectRoot, "rev-parse", "--is-inside-work-tree")
        if (inside == null || inside.trim() != "true") {
            return GitRepoInfo(isGit = false)
        }
        val current = runGit(projectRoot, "rev-parse", "--abbrev-ref", "HEAD")?.trim()?.takeIf { it.isNotEmpty() && it != "HEAD" }
        val branchesOut = runGit(projectRoot, "for-each-ref", "--format=%(refname:short)", "refs/heads")
        val branches = branchesOut?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toList().orEmpty()
        return GitRepoInfo(
            isGit = true,
            currentBranch = current,
            branches = branches,
        )
    }

    fun createWorktree(projectRoot: Path, taskId: String, baseBranch: String?): WorktreeCreated {
        val root = projectRoot.toAbsolutePath().normalize()
        val parent = root.parent ?: root
        val worktreesDir = parent.resolve("${root.fileName}.worktrees")
        Files.createDirectories(worktreesDir)
        val safeId = taskId.replace(Regex("[^a-zA-Z0-9._-]"), "-")
        val wtPath = worktreesDir.resolve(safeId).normalize()
        val branch = "agent/$safeId"
        val args = mutableListOf("worktree", "add", "-b", branch, wtPath.toString())
        if (!baseBranch.isNullOrBlank()) {
            args.add(baseBranch.trim())
        }
        runGitOrThrow(root, *args.toTypedArray())
        return WorktreeCreated(path = wtPath, branch = branch, baseBranch = baseBranch?.trim()?.takeIf { it.isNotEmpty() })
    }

    fun removeWorktree(projectRoot: Path, worktreePath: Path, branch: String?) {
        val root = projectRoot.toAbsolutePath().normalize()
        val wt = worktreePath.toAbsolutePath().normalize()
        if (wt == root || root.startsWith(wt)) {
            return
        }
        runGit(root, "worktree", "remove", "--force", wt.toString())
        if (!branch.isNullOrBlank() && branch.startsWith("agent/")) {
            runGit(root, "branch", "-D", branch)
        }
        if (Files.exists(wt)) {
            runCatching { wt.toFile().deleteRecursively() }
        }
    }

    /**
     * Copies added/modified files and deletes removed files from `worktreePath` into `projectRoot`,
     * compared against `baseBranch` (or `HEAD`). Returns the number of changed paths applied.
     */
    fun applyWorktreeChangesToMain(projectRoot: Path, worktreePath: Path, baseBranch: String?): Int {
        val root = projectRoot.toAbsolutePath().normalize()
        val wt = worktreePath.toAbsolutePath().normalize()
        if (root == wt || !Files.isDirectory(wt)) return 0

        val ref = baseBranch?.trim()?.takeIf { it.isNotEmpty() } ?: "HEAD"
        val applied = LinkedHashSet<String>()

        val diffStatus = runGit(wt, "diff", "--name-status", ref).orEmpty()
        for (line in diffStatus.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val code = parts[0]
            when {
                code.startsWith("D") -> {
                    val rel = safeRelative(parts[1]) ?: continue
                    Files.deleteIfExists(root.resolve(rel))
                    applied.add(rel)
                }
                code.startsWith("R") && parts.size >= 3 -> {
                    val oldRel = safeRelative(parts[1])
                    val newRel = safeRelative(parts[2]) ?: continue
                    if (oldRel != null) Files.deleteIfExists(root.resolve(oldRel))
                    copyFile(wt.resolve(newRel), root.resolve(newRel))
                    applied.add(newRel)
                }
                else -> {
                    val rel = safeRelative(parts[1]) ?: continue
                    copyFile(wt.resolve(rel), root.resolve(rel))
                    applied.add(rel)
                }
            }
        }

        val untracked = runGit(wt, "ls-files", "--others", "--exclude-standard").orEmpty()
        for (raw in untracked.lineSequence()) {
            val rel = safeRelative(raw) ?: continue
            val src = wt.resolve(rel)
            if (Files.isRegularFile(src)) {
                copyFile(src, root.resolve(rel))
                applied.add(rel)
            }
        }

        if (applied.isNotEmpty() && ApplicationManager.getApplication() != null) {
            runCatching { VirtualFileManager.getInstance().asyncRefresh() }
        }
        return applied.size
    }

    internal fun safeRelative(raw: String): String? {
        val cleaned = raw.trim().replace('\\', '/')
        if (cleaned.isEmpty() || cleaned.startsWith("/") || cleaned.contains("..")) return null
        return cleaned
    }

    private fun copyFile(src: Path, dest: Path) {
        if (!Files.exists(src)) return
        dest.parent?.let { Files.createDirectories(it) }
        Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun runGit(cwd: Path, vararg args: String): String? = try {
        val proc = ProcessBuilder(listOf("git") + args)
            .directory(cwd.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val out = proc.inputStream.use { it.readBytes() }
        if (!proc.waitFor(10, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            return null
        }
        if (proc.exitValue() != 0) null else String(out, Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    private fun runGitOrThrow(cwd: Path, vararg args: String): String {
        val proc = ProcessBuilder(listOf("git") + args)
            .directory(cwd.toFile())
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        if (!proc.waitFor(20, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            throw IllegalStateException("git ${args.joinToString(" ")} timed out")
        }
        if (proc.exitValue() != 0) {
            throw IllegalStateException("git ${args.joinToString(" ")} failed: ${out.trim()}")
        }
        return out
    }
}
