package com.openair.ide.bridge

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.openair.ide.editor.OpenAirEditorService
import com.openair.ide.editor.OpenAirVirtualFile
import com.openair.session.AgentEntry
import com.openair.session.AgentTask
import com.openair.session.ProviderSnapshot
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandlerAdapter
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class WebviewBridge(
    private val project: Project,
    private val browser: JBCefBrowser,
    private val file: OpenAirVirtualFile,
) : Disposable {
    private val logger = Logger.getInstance(WebviewBridge::class.java)
    private val taskManager = project.service<TaskManager>()
    private val jsQuery: JBCefJSQuery = JBCefJSQuery.create(browser as JBCefBrowserBase)
    private val webReady = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val pendingScripts = ArrayDeque<String>()

    private val taskListener = object : TaskManagerListener {
        override fun onProvidersChanged(providers: List<ProviderSnapshot>) {
            sendJson(BridgeProtocol.encodeProviders(providers))
        }

        override fun onTaskUpdated(task: AgentTask) {
            if (!file.isNewTask && file.taskId == task.id) {
                sendJson(BridgeProtocol.encodeTaskUpdated(task))
            }
        }

        override fun onEntriesUpdated(taskId: String, entries: List<AgentEntry>) {
            if (!file.isNewTask && file.taskId == taskId) {
                sendJson(BridgeProtocol.encodeEntriesUpdated(taskId, entries))
            }
        }
    }

    init {
        jsQuery.addHandler { raw ->
            try {
                val msg = BridgeProtocol.decodeWebMessage(raw)
                handleWebMessage(msg)
            } catch (e: Exception) {
                logger.warn("Failed to handle OpenAir web message: $raw", e)
            }
            null
        }

        browser.jbCefClient.addLoadHandler(object : CefLoadHandlerAdapter() {
            override fun onLoadEnd(cefBrowser: CefBrowser?, frame: CefFrame?, httpStatusCode: Int) {
                if (frame?.isMain != true || disposed.get()) return
                val injectJs = """
                    window.__openAirSend = function(rawJson) {
                        ${jsQuery.inject("rawJson")}
                    };
                    if (typeof window.__openAirHostReady === 'function') {
                        window.__openAirHostReady();
                    }
                """.trimIndent()
                browser.cefBrowser.executeJavaScript(injectJs, browser.cefBrowser.url, 0)
            }
        }, browser.cefBrowser)

        ThemeSyncService.subscribe(this) { theme ->
            sendJson(BridgeProtocol.encodeTheme(theme))
        }
        taskManager.addListener(taskListener)
    }

    private fun handleWebMessage(msg: WebToHostMessage) {
        when (msg) {
            is WebToHostMessage.Ready -> {
                webReady.set(true)
                val currentTask = file.taskId?.let { taskManager.getTask(it) }
                val currentEntries = file.taskId?.let { taskManager.getEntries(it) }
                val init = InitPayload(
                    tabKind = if (file.isNewTask) "newTask" else "session",
                    taskId = file.taskId,
                    title = currentTask?.title ?: file.displayTitle,
                    projectName = project.name,
                    projectPath = project.basePath ?: "",
                    theme = ThemeSyncService.currentTheme(),
                    providers = taskManager.providerSnapshots(),
                    task = currentTask,
                    entries = currentEntries,
                )
                sendJson(BridgeProtocol.encodeInit(init), immediate = true)
                flushPending()
                if (file.isNewTask) {
                    taskManager.providerSnapshots().forEach { p ->
                        if (p.installed && p.config.isEmpty()) {
                            taskManager.discoverModels(p.id, force = false)
                        }
                    }
                }
            }

            is WebToHostMessage.RefreshProviders -> {
                taskManager.refreshProviders()
            }

            is WebToHostMessage.DiscoverModels -> {
                taskManager.discoverModels(msg.providerId, msg.force)
            }

            is WebToHostMessage.CreateTask -> {
                try {
                    val created = taskManager.createTask(msg.providerId, msg.text, msg.config)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("taskId" to created.id)))
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) {
                            project.service<OpenAirEditorService>().openSession(created.id, created.title)
                        }
                    }
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.SendMessage -> {
                try {
                    taskManager.sendMessage(msg.taskId, msg.text)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("ok" to true)))
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.StopTurn -> taskManager.stopTurn(msg.taskId)

            is WebToHostMessage.AnswerPermission ->
                taskManager.answerPermission(msg.taskId, msg.permissionId, msg.optionId)

            is WebToHostMessage.SetTaskConfig ->
                taskManager.setTaskConfig(msg.taskId, msg.optionId, msg.value)

            is WebToHostMessage.RemoveQueued ->
                taskManager.removeQueued(msg.taskId, msg.queueId)

            is WebToHostMessage.SendQueuedNow ->
                taskManager.sendQueuedNow(msg.taskId, msg.queueId)

            is WebToHostMessage.OpenFile -> openFileInEditor(msg.path, msg.line)

            is WebToHostMessage.OpenNewTask -> {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        project.service<OpenAirEditorService>().openNewTask()
                    }
                }
            }

            is WebToHostMessage.OpenSession -> {
                val task = taskManager.getTask(msg.taskId) ?: return
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        project.service<OpenAirEditorService>().openSession(task.id, task.title)
                    }
                }
            }

            is WebToHostMessage.Unknown -> {
                logger.info("Ignoring unknown OpenAir web message type: ${msg.type}")
            }
        }
    }

    private fun openFileInEditor(rawPath: String, line: Int?) {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return
        val target = File(trimmed).let { f ->
            if (f.isAbsolute) f else File(project.basePath ?: "", trimmed)
        }
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(target) ?: return@invokeLater
            val zeroBasedLine = ((line ?: 1) - 1).coerceAtLeast(0)
            OpenFileDescriptor(project, vf, zeroBasedLine, 0).navigate(true)
        }
    }

    private fun sendJson(json: String, immediate: Boolean = false) {
        if (disposed.get()) return
        val escaped = BridgeProtocol.gson.toJson(json)
        val script = "if (typeof window.__openAirReceive === 'function') { window.__openAirReceive($escaped); }"
        if (!immediate && !webReady.get()) {
            synchronized(pendingScripts) {
                pendingScripts.addLast(script)
            }
            return
        }
        browser.cefBrowser.executeJavaScript(script, browser.cefBrowser.url, 0)
    }

    private fun flushPending() {
        val toRun: List<String>
        synchronized(pendingScripts) {
            toRun = pendingScripts.toList()
            pendingScripts.clear()
        }
        for (script in toRun) {
            browser.cefBrowser.executeJavaScript(script, browser.cefBrowser.url, 0)
        }
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        taskManager.removeListener(taskListener)
        jsQuery.dispose()
    }
}
