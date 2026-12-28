package com.openair.vcs

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import java.nio.file.Files
import java.nio.file.Path

object NativeDiffOpener {
    fun openDiff(project: Project, cwd: Path, relativePath: String, beforeContent: String?) {
        val targetPath = cwd.resolve(relativePath).normalize()
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            val factory = DiffContentFactory.getInstance()
            val fileType = FileTypeManager.getInstance().getFileTypeByFileName(targetPath.fileName.toString())
            val left = factory.create(project, beforeContent ?: "", fileType)
            val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(targetPath.toFile())
            val right = if (vf != null) {
                factory.create(project, vf)
            } else {
                factory.create(project, "", fileType)
            }
            val request = SimpleDiffRequest(
                "OpenAir Changes: $relativePath",
                left,
                right,
                "Before Agent",
                "Current",
            )
            DiffManager.getInstance().showDiff(project, request)
        }
    }

    fun rollbackFile(
        cwd: Path,
        relativePath: String,
        snapshot: BeforeSnapshot,
    ): Boolean {
        if (snapshot.tooLargeOrBinary) return false
        val target = cwd.resolve(relativePath).normalize()
        return try {
            if (snapshot.existed) {
                target.parent?.let { Files.createDirectories(it) }
                Files.writeString(target, snapshot.content ?: "", Charsets.UTF_8)
            } else {
                Files.deleteIfExists(target)
            }
            if (ApplicationManager.getApplication() != null) {
                runCatching {
                    val parentVf = target.parent?.let { LocalFileSystem.getInstance().refreshAndFindFileByIoFile(it.toFile()) }
                    val fileVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(target.toFile())
                    if (fileVf != null) {
                        VfsUtil.markDirtyAndRefresh(true, false, false, fileVf)
                    } else if (parentVf != null) {
                        VfsUtil.markDirtyAndRefresh(true, true, false, parentVf)
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
