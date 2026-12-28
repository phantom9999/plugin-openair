package com.openair.ide.editor

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.ui.JBUI
import com.openair.ide.bridge.LocalResourceSchemeHandler
import com.openair.ide.bridge.WebviewBridge
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import javax.swing.JComponent
import javax.swing.SwingConstants

class OpenAirChatEditor(
    private val project: Project,
    private val file: OpenAirVirtualFile,
) : UserDataHolderBase(), FileEditor {
    private val rootPanel = JBPanel<JBPanel<*>>(BorderLayout())
    private var browser: JBCefBrowser? = null
    private var bridge: WebviewBridge? = null

    init {
        if (JBCefApp.isSupported()) {
            LocalResourceSchemeHandler.ensureRegistered()
            val cefBrowser = JBCefBrowser.createBuilder()
                .setUrl(LocalResourceSchemeHandler.BASE_URL)
                .build()
            browser = cefBrowser
            bridge = WebviewBridge(project, cefBrowser, file)
            rootPanel.add(cefBrowser.component, BorderLayout.CENTER)
        } else {
            val fallback = JBLabel(
                "<html><center>JCEF is not available in this IDE runtime.<br/>Please enable the bundled <b>Web Browser (JCEF)</b> plugin and restart CLion.</center></html>",
                SwingConstants.CENTER,
            ).apply {
                border = JBUI.Borders.empty(24)
            }
            rootPanel.add(fallback, BorderLayout.CENTER)
        }
        project.service<OpenAirEditorService>().registerEditor(file.key, this)
    }

    fun insertContext(snippet: String) {
        bridge?.pushInsertContext(snippet)
    }

    fun focusComposer() {
        bridge?.pushFocusComposer()
    }

    fun cycleThoughtLevel() {
        bridge?.pushCycleThoughtLevel()
    }

    override fun getComponent(): JComponent = rootPanel

    override fun getPreferredFocusedComponent(): JComponent? = browser?.component ?: rootPanel

    override fun getName(): String = file.displayTitle

    override fun getFile(): VirtualFile = file

    override fun setState(state: FileEditorState) = Unit

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = true

    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun dispose() {
        project.service<OpenAirEditorService>().unregisterEditor(file.key, this)
        bridge?.let { Disposer.dispose(it) }
        bridge = null
        browser?.let { Disposer.dispose(it) }
        browser = null
    }
}
