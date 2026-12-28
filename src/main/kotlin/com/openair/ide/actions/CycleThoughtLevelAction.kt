package com.openair.ide.actions

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.openair.ide.editor.OpenAirEditorService

class CycleThoughtLevelAction : DumbAwareAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        project.service<OpenAirEditorService>().cycleActiveThoughtLevel()
    }

    override fun update(e: AnActionEvent) {
        val project = e.project
        val active = project != null && project.service<OpenAirEditorService>().isOpenAirEditorSelected()
        e.presentation.isEnabled = active
    }
}
