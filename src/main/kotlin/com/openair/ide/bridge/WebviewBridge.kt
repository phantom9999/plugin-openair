package com.openair.ide.bridge

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.openair.ide.context.ProjectFileSearchService
import com.openair.ide.editor.OpenAirEditorService
import com.openair.ide.editor.OpenAirVirtualFile
import com.openair.ide.settings.OpenAirCodingAgentsConfigurable
import com.openair.ide.settings.OpenAirGeneralConfigurable
import com.openair.ide.settings.OpenAirSettingsConfigurable
import com.openair.settings.OpenAirSettings
import com.openair.session.AgentChange
import com.openair.session.AgentEntry
import com.openair.session.AgentPromptPayload
import com.openair.session.AgentTask
import com.openair.session.ProviderSnapshot
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import com.openair.vcs.WorktreeManager
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandlerAdapter
import java.io.File
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

class WebviewBridge(
    private val project: Project,
    private val browser: JBCefBrowser,
    private val file: OpenAirVirtualFile,
) : Disposable {
    private val logger = Logger.getInstance(WebviewBridge::class.java)
    private val taskManager = project.service<TaskManager>()
    private val fileSearch = project.service<ProjectFileSearchService>()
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

        override fun onChangesUpdated(taskId: String, changes: List<AgentChange>) {
            if (!file.isNewTask && file.taskId == taskId) {
                sendJson(BridgeProtocol.encodeChangesUpdated(taskId, changes))
            }
        }

        override fun onSubagentEntriesUpdated(taskId: String, subagentId: String, entries: List<AgentEntry>) {
            if (!file.isNewTask && file.taskId == taskId) {
                sendJson(BridgeProtocol.encodeSubagentEntriesUpdated(taskId, subagentId, entries))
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
        OpenAirSettings.addChangeListener(this) {
            sendJson(BridgeProtocol.encodeSettings(OpenAirSettings.currentUiSettings()))
        }
        taskManager.addListener(taskListener)
    }

    fun pushInsertContext(snippet: String) {
        sendJson(BridgeProtocol.encodeInsertContext(snippet))
    }

    fun pushFocusComposer() {
        sendJson(BridgeProtocol.encodeFocusComposer())
    }

    fun pushCycleThoughtLevel() {
        sendJson(BridgeProtocol.encodeCycleThoughtLevel())
    }

    private fun handleWebMessage(msg: WebToHostMessage) {
        when (msg) {
            is WebToHostMessage.Ready -> {
                webReady.set(true)
                val currentTask = file.taskId?.let { taskManager.getTask(it) }
                val currentEntries = file.taskId?.let { taskManager.getEntries(it) }
                val currentChanges = file.taskId?.let { taskManager.getChanges(it) }
                val gitInfo = if (file.isNewTask) {
                    project.basePath?.let { WorktreeManager.inspectRepo(Path.of(it)) }
                } else null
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
                    changes = currentChanges,
                    gitInfo = gitInfo,
                    settings = OpenAirSettings.currentUiSettings(),
                )
                sendJson(BridgeProtocol.encodeInit(init), immediate = true)
                flushPending()
                if (file.isNewTask) {
                    taskManager.providerSnapshots().forEach { p ->
                        if (p.installed && !p.hidden && p.config.isEmpty()) {
                            taskManager.discoverModels(p.id, force = false)
                        }
                    }
                }
            }

            is WebToHostMessage.RefreshProviders -> taskManager.refreshProviders()

            is WebToHostMessage.DiscoverModels -> taskManager.discoverModels(msg.providerId, msg.force)

            is WebToHostMessage.SearchFiles -> {
                try {
                    val matches = fileSearch.searchFiles(msg.query)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = matches))
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.CreateTask -> {
                try {
                    val payload = AgentPromptPayload(
                        text = msg.text,
                        files = msg.files,
                        images = msg.images,
                    )
                    val created = taskManager.createTask(
                        providerId = msg.providerId,
                        payload = payload,
                        choices = msg.config,
                        isolation = msg.isolation,
                        baseBranch = msg.baseBranch,
                    )
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("taskId" to created.id)))
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) {
                            project.service<OpenAirEditorService>().openSession(
                                taskId = created.id,
                                title = created.title,
                                closeNewTask = file.isNewTask,
                            )
                        }
                    }
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.SendMessage -> {
                try {
                    val payload = AgentPromptPayload(
                        text = msg.text,
                        files = msg.files,
                        images = msg.images,
                    )
                    taskManager.sendMessage(msg.taskId, payload)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("ok" to true)))
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.StopTurn -> taskManager.stopTurn(msg.taskId)

            is WebToHostMessage.AnswerPermission ->
                taskManager.answerPermission(msg.taskId, msg.permissionId, msg.optionId)

            is WebToHostMessage.AnswerElicitation ->
                taskManager.answerElicitation(msg.taskId, msg.elicitationId, msg.action, msg.values)

            is WebToHostMessage.GetSubagentEntries -> {
                val list = taskManager.getSubagentEntries(msg.taskId, msg.subagentId)
                sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = list))
            }

            is WebToHostMessage.ForkTask -> {
                try {
                    val forked = taskManager.forkTask(msg.taskId, msg.entryIndex)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("taskId" to forked.id)))
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) {
                            project.service<OpenAirEditorService>().openSession(forked.id, forked.title)
                        }
                    }
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.RollbackToEntry -> {
                val text = taskManager.rollbackToEntry(msg.taskId, msg.entryIndex)
                sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("text" to text)))
            }

            is WebToHostMessage.RetryLastTurn -> taskManager.retryLastTurn(msg.taskId)

            is WebToHostMessage.ApplyWorktree -> {
                try {
                    val count = taskManager.applyWorktreeChanges(msg.taskId)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("applied" to count)))
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.SetTaskConfig ->
                taskManager.setTaskConfig(msg.taskId, msg.optionId, msg.value)

            is WebToHostMessage.RemoveQueued ->
                taskManager.removeQueued(msg.taskId, msg.queueId)

            is WebToHostMessage.SendQueuedNow ->
                taskManager.sendQueuedNow(msg.taskId, msg.queueId)

            is WebToHostMessage.OpenFile -> openFileInEditor(msg.path, msg.line)

            is WebToHostMessage.OpenDiff -> taskManager.openChangeDiff(msg.taskId, msg.path)

            is WebToHostMessage.RollbackFile -> {
                try {
                    val updated = taskManager.rollbackChange(msg.taskId, msg.path)
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = updated))
                } catch (e: Exception) {
                    sendJson(BridgeProtocol.encodeResponse(msg.id, ok = false, error = e.message))
                }
            }

            is WebToHostMessage.OpenSettings -> {
                val targetClass = when (msg.section) {
                    "general" -> OpenAirGeneralConfigurable::class.java
                    "agents" -> OpenAirCodingAgentsConfigurable::class.java
                    else -> OpenAirSettingsConfigurable::class.java
                }
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        ShowSettingsUtil.getInstance()
                            .showSettingsDialog(project, targetClass)
                    }
                }
            }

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

    private fun openFileInEditor(rawPath: String, explicitLine: Int?) {
        val (cleanPath, line) = BridgeProtocol.parseFileTarget(rawPath, explicitLine)
        if (cleanPath.isEmpty()) return
        val target = File(cleanPath).let { f ->
            if (f.isAbsolute) f else File(project.basePath ?: "", cleanPath)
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
