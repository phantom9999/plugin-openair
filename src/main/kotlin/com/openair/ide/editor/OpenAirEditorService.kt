package com.openair.ide.editor

import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
class OpenAirEditorService(private val project: Project) {
    private val newTaskFile: OpenAirVirtualFile = OpenAirVirtualFile.newTask()
    private val sessionFiles = ConcurrentHashMap<String, OpenAirVirtualFile>()

    fun openNewTask() {
        FileEditorManager.getInstance(project).openFile(newTaskFile, true)
    }

    fun openSession(taskId: String, title: String, providerId: String? = "claude-acp") {
        val file = sessionFiles.computeIfAbsent(taskId) {
            OpenAirVirtualFile.session(taskId = taskId, title = title, providerId = providerId)
        }
        if (title.isNotBlank()) {
            file.displayTitle = title
        }
        val fem = FileEditorManager.getInstance(project)
        fem.openFile(file, true)
        fem.updateFilePresentation(file)
    }
}
