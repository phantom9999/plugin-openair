package com.openair.ide.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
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
import com.openair.ide.editor.OpenAirEditorService
import java.awt.BorderLayout
import java.awt.Component
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JList
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

private sealed interface SidebarRow {
    data class GroupHeader(val label: String, val count: Int) : SidebarRow
    data class DemoSession(
        val id: String,
        val title: String,
        val group: String,
        val provider: String,
    ) : SidebarRow
}

class OpenAirToolWindowFactory : ToolWindowFactory, DumbAware {
    private val sampleSessions = listOf(
        SidebarRow.DemoSession(
            id = "demo-running-1",
            title = "Refactor CMake targets",
            group = "Running",
            provider = "claude-acp",
        ),
        SidebarRow.DemoSession(
            id = "demo-ready-1",
            title = "Explain memory allocator",
            group = "Ready",
            provider = "codex-acp",
        ),
        SidebarRow.DemoSession(
            id = "demo-ready-2",
            title = "Add unit tests for parser",
            group = "Ready",
            provider = "antigravity-acp",
        ),
    )

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val editorService = project.service<OpenAirEditorService>()
        val root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
        }

        val header = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
            border = JBUI.Borders.emptyBottom(8)
            add(JBLabel("Sessions").apply {
                font = JBUI.Fonts.label().asBold()
            }, BorderLayout.WEST)
            add(JButton("New Task", AllIcons.General.Add).apply {
                addActionListener { editorService.openNewTask() }
            }, BorderLayout.EAST)
        }

        val searchField = SearchTextField(false).apply {
            textEditor.emptyText.text = "Filter sessions..."
        }

        val listModel = DefaultListModel<SidebarRow>()
        val list = JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = SidebarCellRenderer()
            border = JBUI.Borders.emptyTop(4)
        }

        fun rebuildList(filter: String) {
            listModel.clear()
            val q = filter.trim().lowercase()
            val matched = sampleSessions.filter {
                q.isEmpty() || it.title.lowercase().contains(q) || it.provider.lowercase().contains(q)
            }
            for ((group, rows) in matched.groupBy { it.group }) {
                listModel.addElement(SidebarRow.GroupHeader(group, rows.size))
                rows.forEach { listModel.addElement(it) }
            }
        }

        rebuildList("")

        searchField.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                rebuildList(searchField.text)
            }
        })

        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val idx = list.locationToIndex(e.point)
                if (idx < 0) return
                val row = listModel.getElementAt(idx)
                if (row is SidebarRow.DemoSession && e.clickCount >= 1) {
                    editorService.openSession(row.id, row.title, row.provider)
                }
            }
        })

        val topPanel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6))).apply {
            add(header, BorderLayout.NORTH)
            add(searchField, BorderLayout.SOUTH)
        }

        val footer = JBLabel("M0 scaffold · Click a session to open in editor area").apply {
            foreground = UIUtil.getContextHelpForeground()
            font = JBUI.Fonts.smallFont()
            border = JBUI.Borders.emptyTop(8)
        }

        root.add(topPanel, BorderLayout.NORTH)
        root.add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
        }, BorderLayout.CENTER)
        root.add(footer, BorderLayout.SOUTH)

        val content = ContentFactory.getInstance().createContent(root, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

private class SidebarCellRenderer : ListCellRenderer<SidebarRow> {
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

        is SidebarRow.DemoSession -> JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(6), 0)).apply {
            border = JBUI.Borders.empty(6, 10)
            background = if (isSelected) {
                UIUtil.getListSelectionBackground(list.hasFocus())
            } else {
                UIUtil.getPanelBackground()
            }
            val fg = if (isSelected) {
                UIUtil.getListSelectionForeground(list.hasFocus())
            } else {
                UIUtil.getLabelForeground()
            }
            val icon = if (value.group == "Running") {
                AllIcons.Process.Step_1
            } else {
                AllIcons.General.InspectionsOK
            }
            add(JBLabel(value.title, icon, JBLabel.LEFT).apply {
                foreground = fg
            }, BorderLayout.CENTER)
            add(JBLabel(value.provider).apply {
                foreground = if (isSelected) fg else JBColor.GRAY
                font = JBUI.Fonts.smallFont()
            }, BorderLayout.EAST)
        }
    }
}
