package com.openair.ide.bridge

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.util.concurrency.AppExecutorUtil
import com.openair.ide.editor.OpenAirEditorService
import com.openair.ide.editor.OpenAirVirtualFile
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandlerAdapter
import java.time.Instant
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class WebviewBridge(
    private val project: Project,
    private val browser: JBCefBrowser,
    private val file: OpenAirVirtualFile,
) : Disposable {
    private val logger = Logger.getInstance(WebviewBridge::class.java)
    private val jsQuery: JBCefJSQuery = JBCefJSQuery.create(browser as JBCefBrowserBase)
    private val webReady = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val pendingScripts = ArrayDeque<String>()
    private val activeStreams = mutableListOf<ScheduledFuture<*>>()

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
    }

    private fun handleWebMessage(msg: WebToHostMessage) {
        when (msg) {
            is WebToHostMessage.Ready -> {
                webReady.set(true)
                val init = InitPayload(
                    tabKind = if (file.isNewTask) "newTask" else "session",
                    taskId = file.taskId,
                    provider = file.providerId,
                    title = file.displayTitle,
                    projectName = project.name,
                    projectPath = project.basePath ?: "",
                    theme = ThemeSyncService.currentTheme(),
                )
                sendJson(BridgeProtocol.encodeInit(init), immediate = true)
                flushPending()
            }

            is WebToHostMessage.Ping -> {
                val result = PingResult(
                    ideVersion = ApplicationInfo.getInstance().fullVersion,
                    jbrVersion = System.getProperty("java.version") ?: "unknown",
                    serverTime = Instant.now().toString(),
                )
                sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = result))
            }

            is WebToHostMessage.SimulateStream -> {
                sendJson(BridgeProtocol.encodeResponse(msg.id, ok = true, result = mapOf("started" to true)))
                startSimulatedStream(msg.prompt)
            }

            is WebToHostMessage.OpenNewTask -> {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        project.service<OpenAirEditorService>().openNewTask()
                    }
                }
            }

            is WebToHostMessage.OpenSession -> {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        project.service<OpenAirEditorService>().openSession(
                            taskId = msg.taskId.ifBlank { "demo-${System.currentTimeMillis()}" },
                            title = msg.title,
                            providerId = msg.provider ?: "claude-acp",
                        )
                    }
                }
            }

            is WebToHostMessage.UpdateTitle -> {
                if (msg.title.isNotBlank()) {
                    file.displayTitle = msg.title
                }
            }

            is WebToHostMessage.Unknown -> {
                logger.info("Ignoring unknown OpenAir web message type: ${msg.type}")
            }
        }
    }

    private fun startSimulatedStream(prompt: String) {
        val chunks = listOf(
            StreamChunkPayload(kind = "thinking", text = "正在分析 CLion 项目「${project.name}」的上下文..."),
            StreamChunkPayload(kind = "tool", toolTitle = "Read CMakeLists.txt", toolKind = "read", toolStatus = "running"),
            StreamChunkPayload(kind = "tool", toolTitle = "Read CMakeLists.txt", toolKind = "read", toolStatus = "completed"),
            StreamChunkPayload(kind = "text", text = "已通过 JCEF 桥收到你的消息：「$prompt」。\n\n"),
            StreamChunkPayload(kind = "text", text = "这是来自 Kotlin Host（CLion ${ApplicationInfo.getInstance().fullVersion}）的 "),
            StreamChunkPayload(kind = "text", text = "模拟流式推送。M1 阶段将此处替换为真实的 ACP v1/v2 子进程事件流。"),
            StreamChunkPayload(kind = "done"),
        )
        val scheduler = AppExecutorUtil.getAppScheduledExecutorService()
        synchronized(activeStreams) {
            chunks.forEachIndexed { idx, chunk ->
                val future = scheduler.schedule({
                    if (!disposed.get()) {
                        sendJson(BridgeProtocol.encodeStreamChunk(chunk))
                    }
                }, 140L * (idx + 1), TimeUnit.MILLISECONDS)
                activeStreams.add(future)
            }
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
        synchronized(activeStreams) {
            activeStreams.forEach { it.cancel(false) }
            activeStreams.clear()
        }
        jsQuery.dispose()
    }
}
