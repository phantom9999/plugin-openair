package com.openair.ide.toolwindow

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import com.openair.acp.ProviderRegistry
import com.openair.ide.editor.OpenAirEditorService
import com.openair.session.ExternalSessionInfo
import com.openair.session.TaskManager
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel

class ImportSessionsDialog(private val project: Project) : DialogWrapper(project) {
    private val taskManager = project.service<TaskManager>()
    private val specs = ProviderRegistry.listSpecs()
    private val providerCombo = ComboBox(specs.map { it.name }.toTypedArray())
    private val statusLabel = JBLabel("Select a harness and click Refresh to list external ACP sessions.")
    private val listModel = DefaultListModel<ExternalSessionInfo>()
    private val list = JBList(listModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = ExternalSessionRenderer()
    }

    init {
        title = "Import External ACP Session"
        setOKButtonText("Import")
        init()
        isOKActionEnabled = false
        list.addListSelectionListener {
            isOKActionEnabled = list.selectedValue != null
        }
        providerCombo.addActionListener { refreshSessions() }
        refreshSessions()
    }

    override fun createCenterPanel(): JComponent {
        val refreshBtn = JButton("Refresh").apply {
            addActionListener { refreshSessions() }
        }
        val top = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
            add(providerCombo, BorderLayout.CENTER)
            add(refreshBtn, BorderLayout.EAST)
        }
        return JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(8))).apply {
            preferredSize = Dimension(JBUI.scale(520), JBUI.scale(340))
            add(top, BorderLayout.NORTH)
            add(JBScrollPane(list), BorderLayout.CENTER)
            add(statusLabel, BorderLayout.SOUTH)
        }
    }

    private fun refreshSessions() {
        val spec = specs.getOrNull(providerCombo.selectedIndex) ?: return
        listModel.clear()
        isOKActionEnabled = false
        statusLabel.text = "Querying ${spec.name}…"
        AppExecutorUtil.getAppExecutorService().submit {
            val result = runCatching { taskManager.listExternalSessions(spec.id) }
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                result.onSuccess { sessions ->
                    listModel.clear()
                    sessions.forEach { listModel.addElement(it) }
                    statusLabel.text = if (sessions.isEmpty()) {
                        "No sessions returned by ${spec.name} (or session/list is unsupported)."
                    } else {
                        "Found ${sessions.size} session(s)."
                    }
                }.onFailure { err ->
                    statusLabel.text = "Failed: ${err.message}"
                }
            }
        }
    }

    override fun doOKAction() {
        val selected = list.selectedValue ?: return
        val task = taskManager.importExternalSession(selected)
        project.service<OpenAirEditorService>().openSession(task.id, task.title)
        super.doOKAction()
    }
}

private class ExternalSessionRenderer : ListCellRenderer<ExternalSessionInfo> {
    override fun getListCellRendererComponent(
        list: JList<out ExternalSessionInfo>,
        value: ExternalSessionInfo,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean,
    ): Component = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(2))).apply {
        border = JBUI.Borders.empty(6, 8)
        background = if (isSelected) list.selectionBackground else list.background
        val fg = if (isSelected) list.selectionForeground else list.foreground
        add(JBLabel(value.title).apply { foreground = fg }, BorderLayout.CENTER)
        add(JBLabel("${value.sessionId} · ${value.cwd}").apply {
            foreground = fg
            font = JBUI.Fonts.smallFont()
        }, BorderLayout.SOUTH)
    }
}
