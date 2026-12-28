package com.openair.ide.actions

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.openair.ide.editor.OpenAirEditorService
import java.nio.file.Path

class SendToAgentAction : DumbAwareAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val basePath = project.basePath?.let { Path.of(it).normalize() } ?: return
        val editor = e.getData(CommonDataKeys.EDITOR)
        val snippet = if (editor != null) {
            val vf = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
            val rel = toRelative(basePath, vf.path) ?: return
            val sel = editor.selectionModel
            if (sel.hasSelection()) {
                val doc = editor.document
                val startLine = doc.getLineNumber(sel.selectionStart) + 1
                val endOffset = (sel.selectionEnd - 1).coerceAtLeast(sel.selectionStart)
                val endLine = doc.getLineNumber(endOffset) + 1
                if (startLine == endLine) "@$rel#L$startLine" else "@$rel#L$startLine-$endLine"
            } else {
                "@$rel"
            }
        } else {
            val files = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)
                ?: e.getData(CommonDataKeys.VIRTUAL_FILE)?.let { arrayOf(it) }
                ?: return
            files.mapNotNull { toRelative(basePath, it.path)?.let { rel -> "@$rel" } }
                .joinToString(" ")
                .takeIf { it.isNotEmpty() } ?: return
        }
        project.service<OpenAirEditorService>().sendContextToAgent(snippet)
    }

    override fun update(e: AnActionEvent) {
        val project = e.project
        val hasFile = e.getData(CommonDataKeys.VIRTUAL_FILE) != null ||
            !e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY).isNullOrEmpty()
        e.presentation.isEnabledAndVisible = project != null && hasFile
    }

    private fun toRelative(base: Path, rawPath: String): String? = try {
        val target = Path.of(rawPath).normalize()
        if (target.startsWith(base)) {
            base.relativize(target).toString().replace('\\', '/')
        } else {
            rawPath.replace('\\', '/')
        }
    } catch (_: Exception) {
        null
    }
}
