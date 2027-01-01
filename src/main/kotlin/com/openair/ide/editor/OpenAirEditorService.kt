package com.openair.ide.editor

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.openair.session.AgentTask
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
class OpenAirEditorService(private val project: Project) {
    private val newTaskFile: OpenAirVirtualFile = OpenAirVirtualFile.newTask()
    private val sessionFiles = ConcurrentHashMap<String, OpenAirVirtualFile>()
    private val openEditors = ConcurrentHashMap<String, OpenAirChatEditor>()
    private val taskManager = project.service<TaskManager>()

    @Volatile
    private var lastActiveKey: String? = null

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

        project.messageBus.connect().subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    val f = event.newFile as? OpenAirVirtualFile ?: return
                    lastActiveKey = f.key
                }
            },
        )
    }

    internal fun registerEditor(key: String, editor: OpenAirChatEditor) {
        openEditors[key] = editor
        lastActiveKey = key
    }

    internal fun unregisterEditor(key: String, editor: OpenAirChatEditor) {
        openEditors.remove(key, editor)
        if (lastActiveKey == key) {
            lastActiveKey = openEditors.keys.firstOrNull()
        }
    }

    fun isOpenAirEditorSelected(): Boolean =
        FileEditorManager.getInstance(project).selectedEditor is OpenAirChatEditor

    private fun openTab(file: OpenAirVirtualFile) {
        OpenFileDescriptor(project, file).navigate(true)
    }

    fun openNewTask() {
        openTab(newTaskFile)
    }

    fun openSession(taskId: String, title: String? = null, closeNewTask: Boolean = false) {
        val task = taskManager.getTask(taskId)
        val displayTitle = title?.takeIf { it.isNotBlank() } ?: task?.title ?: "Session"
        val providerId = task?.provider ?: "claude-acp"
        val file = sessionFiles.computeIfAbsent(taskId) {
            OpenAirVirtualFile.session(taskId = taskId, title = displayTitle, providerId = providerId)
        }
        file.displayTitle = displayTitle
        taskManager.markRead(taskId)
        val fem = FileEditorManager.getInstance(project)
        openTab(file)
        fem.updateFilePresentation(file)
        if (closeNewTask && fem.isFileOpen(newTaskFile)) {
            fem.closeFile(newTaskFile)
        }
    }

    fun sendContextToAgent(snippet: String) {
        val targetEditor = resolveTargetEditor(preferSession = true)
        if (targetEditor != null) {
            val file = targetEditor.file as? OpenAirVirtualFile
            if (file != null) {
                openTab(file)
            }
            targetEditor.insertContext(snippet)
            targetEditor.focusComposer()
            return
        }
        openNewTask()
        ApplicationManager.getApplication().invokeLater {
            openEditors[newTaskFile.key]?.let { editor ->
                editor.insertContext(snippet)
                editor.focusComposer()
            }
        }
    }

    fun focusActiveComposer() {
        val editor = resolveTargetEditor(preferSession = false) ?: return
        val file = editor.file as? OpenAirVirtualFile
        if (file != null) {
            openTab(file)
        }
        editor.focusComposer()
    }

    fun cycleActiveThoughtLevel() {
        val selected = FileEditorManager.getInstance(project).selectedEditor as? OpenAirChatEditor ?: return
        val file = selected.file as? OpenAirVirtualFile ?: return
        if (file.isNewTask) {
            selected.cycleThoughtLevel()
        } else {
            file.taskId?.let { taskManager.cycleThoughtLevel(it) }
        }
    }

    private fun resolveTargetEditor(preferSession: Boolean): OpenAirChatEditor? {
        val selected = FileEditorManager.getInstance(project).selectedEditor as? OpenAirChatEditor
        if (selected != null) return selected
        lastActiveKey?.let { key ->
            openEditors[key]?.let { return it }
        }
        if (preferSession) {
            openEditors.entries.firstOrNull { it.key.startsWith("session:") }?.value?.let { return it }
        }
        return openEditors.values.firstOrNull()
    }
}
