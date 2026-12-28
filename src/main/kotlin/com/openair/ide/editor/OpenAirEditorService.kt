package com.openair.ide.editor

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.openair.session.AgentTask
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
class OpenAirEditorService(private val project: Project) {
    private val newTaskFile: OpenAirVirtualFile = OpenAirVirtualFile.newTask()
    private val sessionFiles = ConcurrentHashMap<String, OpenAirVirtualFile>()
    private val taskManager = project.service<TaskManager>()

    init {
        taskManager.addListener(object : TaskManagerListener {
            override fun onTaskUpdated(task: AgentTask) {
                val file = sessionFiles[task.id] ?: return
                if (file.displayTitle != task.title) {
                    file.displayTitle = task.title
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) {
                            FileEditorManager.getInstance(project).updateFilePresentation(file)
                        }
                    }
                }
            }

            override fun onTaskDeleted(taskId: String) {
                val file = sessionFiles.remove(taskId) ?: return
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        FileEditorManager.getInstance(project).closeFile(file)
                    }
                }
            }
        })
    }

    fun openNewTask() {
        FileEditorManager.getInstance(project).openFile(newTaskFile, true)
    }

    fun openSession(taskId: String, title: String? = null) {
        val task = taskManager.getTask(taskId)
        val displayTitle = title?.takeIf { it.isNotBlank() } ?: task?.title ?: "Session"
        val providerId = task?.provider ?: "claude-acp"
        val file = sessionFiles.computeIfAbsent(taskId) {
            OpenAirVirtualFile.session(taskId = taskId, title = displayTitle, providerId = providerId)
        }
        file.displayTitle = displayTitle
        taskManager.markRead(taskId)
        val fem = FileEditorManager.getInstance(project)
        fem.openFile(file, true)
        fem.updateFilePresentation(file)
    }
}
