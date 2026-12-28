package com.openair.ide.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.openair.acp.ProviderRegistry
import com.openair.ide.editor.OpenAirEditorService
import com.openair.ide.settings.OpenAirSettingsConfigurable
import com.openair.session.AgentStatus
import com.openair.session.AgentTask
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import java.awt.BorderLayout
import java.awt.Component
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent

private sealed interface SidebarRow {
    data class GroupHeader(val label: String, val count: Int) : SidebarRow
    data class TaskRow(val task: AgentTask) : SidebarRow
}

class OpenAirToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val taskManager = project.service<TaskManager>()
        val editorService = project.service<OpenAirEditorService>()

        val root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
        }

        val countLabel = JBLabel("").apply {
            foreground = UIUtil.getContextHelpForeground()
            font = JBUI.Fonts.smallFont()
        }

        val headerLeft = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(JBLabel("Sessions").apply {
                font = JBUI.Fonts.label().asBold()
            }, BorderLayout.WEST)
            add(countLabel, BorderLayout.CENTER)
        }

        val headerActions = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = false
            val utilRow = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(2), 0)).apply {
                isOpaque = false
                add(JButton("Import").apply {
                    toolTipText = "Import external ACP session"
                    addActionListener { ImportSessionsDialog(project).show() }
                }, BorderLayout.WEST)
                add(JButton(AllIcons.General.Settings).apply {
                    toolTipText = "OpenAir Settings"
                    addActionListener {
                        ShowSettingsUtil.getInstance()
                            .showSettingsDialog(project, OpenAirSettingsConfigurable::class.java)
                    }
                }, BorderLayout.EAST)
            }
            add(utilRow, BorderLayout.WEST)
            add(JButton("New Task", AllIcons.General.Add).apply {
                addActionListener { editorService.openNewTask() }
            }, BorderLayout.EAST)
        }

        val header = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
            border = JBUI.Borders.emptyBottom(8)
            add(headerLeft, BorderLayout.WEST)
            add(headerActions, BorderLayout.EAST)
        }

        val searchField = SearchTextField(false).apply {
            textEditor.emptyText.text = "Filter sessions..."
        }

        val listModel = DefaultListModel<SidebarRow>()
        val providerNames = ProviderRegistry.listSpecs().associate { it.id to it.name }

        val list = JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = SidebarCellRenderer(providerNames)
            border = JBUI.Borders.emptyTop(4)
            emptyText.text = "No sessions yet. Click \"New Task\" to start."
        }

        fun rebuildList() {
            val selectedId = (list.selectedValue as? SidebarRow.TaskRow)?.task?.id
            val q = searchField.text.trim().lowercase()
            val all = taskManager.listTasks()
            val waitingCount = all.count { it.status == AgentStatus.NEEDS_INPUT || (it.unread && it.status != AgentStatus.ARCHIVED) }
            countLabel.text = if (waitingCount > 0) "($waitingCount)" else ""

            val filtered = all.filter { task ->
                q.isEmpty() ||
                    task.title.lowercase().contains(q) ||
                    task.provider.lowercase().contains(q) ||
                    (task.model?.lowercase()?.contains(q) == true)
            }

            listModel.clear()
            val groups = listOf(
                "Pinned" to filtered.filter { it.pinned && it.status != AgentStatus.ARCHIVED },
                "Needs Input" to filtered.filter { !it.pinned && it.status == AgentStatus.NEEDS_INPUT },
                "Failed" to filtered.filter { !it.pinned && (it.status == AgentStatus.FAILED || it.status == AgentStatus.LIMITED) },
                "Running" to filtered.filter { !it.pinned && (it.status == AgentStatus.STARTING || it.status == AgentStatus.RUNNING) },
                "Ready" to filtered.filter { !it.pinned && it.status == AgentStatus.READY },
                "Archived" to filtered.filter { it.status == AgentStatus.ARCHIVED },
            )
            var restoreIdx = -1
            for ((label, rows) in groups) {
                if (rows.isEmpty()) continue
                listModel.addElement(SidebarRow.GroupHeader(label, rows.size))
                for (task in rows) {
                    if (task.id == selectedId) restoreIdx = listModel.size()
                    listModel.addElement(SidebarRow.TaskRow(task))
                }
            }
            if (restoreIdx >= 0) {
                list.selectedIndex = restoreIdx
            }
        }

        fun showTaskMenu(component: Component, x: Int, y: Int, task: AgentTask) {
            val menu = JPopupMenu()
            menu.add(JMenuItem("Open").apply {
                addActionListener { editorService.openSession(task.id, task.title) }
            })
            menu.add(JMenuItem("Rename…").apply {
                addActionListener {
                    val renamed = Messages.showInputDialog(
                        project,
                        "Enter a new title for this session:",
                        "Rename Session",
                        null,
                        task.title,
                        null,
                    )
                    if (!renamed.isNullOrBlank()) {
                        taskManager.renameTask(task.id, renamed)
                    }
                }
            })
            menu.add(JMenuItem(if (task.pinned) "Unpin" else "Pin").apply {
                addActionListener { taskManager.setPinned(task.id, !task.pinned) }
            })
            if (!task.status.isBusy()) {
                val isArchived = task.status == AgentStatus.ARCHIVED
                menu.add(JMenuItem(if (isArchived) "Unarchive" else "Archive").apply {
                    addActionListener { taskManager.setArchived(task.id, !isArchived) }
                })
            }
            menu.addSeparator()
            menu.add(JMenuItem("Delete…").apply {
                addActionListener {
                    val answer = Messages.showYesNoDialog(
                        project,
                        "Delete session \"${task.title}\"?",
                        "Delete Session",
                        Messages.getWarningIcon(),
                    )
                    if (answer == Messages.YES) {
                        taskManager.deleteTask(task.id)
                    }
                }
            })
            menu.show(component, x, y)
        }

        searchField.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                rebuildList()
            }
        })

        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val idx = list.locationToIndex(e.point)
                if (idx < 0) return
                val row = listModel.getElementAt(idx) as? SidebarRow.TaskRow ?: return
                if (SwingUtilities.isLeftMouseButton(e)) {
                    editorService.openSession(row.task.id, row.task.title)
                }
            }

            override fun mousePressed(e: MouseEvent) = maybeShowPopup(e)
            override fun mouseReleased(e: MouseEvent) = maybeShowPopup(e)

            private fun maybeShowPopup(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val idx = list.locationToIndex(e.point)
                if (idx < 0) return
                list.selectedIndex = idx
                val row = listModel.getElementAt(idx) as? SidebarRow.TaskRow ?: return
                showTaskMenu(list, e.x, e.y, row.task)
            }
        })

        val listener = object : TaskManagerListener {
            override fun onTasksChanged() {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) rebuildList()
                }
            }
        }
        taskManager.addListener(listener)
        rebuildList()

        val topPanel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6))).apply {
            add(header, BorderLayout.NORTH)
            add(searchField, BorderLayout.SOUTH)
        }

        root.add(topPanel, BorderLayout.NORTH)
        root.add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
        }, BorderLayout.CENTER)

        val content = ContentFactory.getInstance().createContent(root, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

private class SidebarCellRenderer(
    private val providerNames: Map<String, String>,
) : ListCellRenderer<SidebarRow> {
    override fun getListCellRendererComponent(
        list: JList<out SidebarRow>,
        value: SidebarRow,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean,
    ): Component = when (value) {
        is SidebarRow.GroupHeader -> JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 4, 4, 4)
            add(JBLabel("${value.label} (${value.count})").apply {
                foreground = UIUtil.getContextHelpForeground()
                font = JBUI.Fonts.smallFont().asBold()
            }, BorderLayout.WEST)
        }

        is SidebarRow.TaskRow -> {
            val task = value.task
            val bg = if (isSelected) UIUtil.getListSelectionBackground(list.hasFocus()) else UIUtil.getPanelBackground()
            val fg = if (isSelected) UIUtil.getListSelectionForeground(list.hasFocus()) else UIUtil.getLabelForeground()
            val muted = if (isSelected) fg else JBColor.GRAY
            val icon = when (task.status) {
                AgentStatus.NEEDS_INPUT -> AllIcons.General.Warning
                AgentStatus.STARTING, AgentStatus.RUNNING -> AllIcons.Process.Step_1
                AgentStatus.FAILED, AgentStatus.LIMITED -> AllIcons.General.Error
                AgentStatus.READY -> AllIcons.General.InspectionsOK
                AgentStatus.ARCHIVED -> AllIcons.FileTypes.Archive
            }
            val titleText = if (task.unread) "● ${task.title}" else task.title
            val meta = buildString {
                append(providerNames[task.provider] ?: task.provider)
                append(" · ")
                append(relativeAge(task.updatedMs))
            }
            JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), JBUI.scale(2))).apply {
                border = JBUI.Borders.empty(6, 10)
                background = bg
                add(JBLabel(titleText, icon, JBLabel.LEFT).apply {
                    foreground = fg
                    if (task.unread) font = JBUI.Fonts.label().asBold()
                }, BorderLayout.CENTER)
                add(JBLabel(meta).apply {
                    foreground = muted
                    font = JBUI.Fonts.smallFont()
                }, BorderLayout.SOUTH)
            }
        }
    }

    private fun relativeAge(updatedMs: Long): String {
        val diffSec = ((System.currentTimeMillis() - updatedMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> "just now"
            diffSec < 3600 -> "${diffSec / 60}m"
            diffSec < 86400 -> "${diffSec / 3600}h"
            else -> "${diffSec / 86400}d"
        }
    }
}
