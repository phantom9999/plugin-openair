package com.openair.ide.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.StartupUiUtil
import com.intellij.util.ui.UIUtil
import com.openair.acp.ProviderRegistry
import com.openair.ide.editor.OpenAirEditorService
import com.openair.ide.settings.OpenAirSettingsConfigurable
import com.openair.session.AgentStatus
import com.openair.session.AgentTask
import com.openair.session.TaskManager
import com.openair.session.TaskManagerListener
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import javax.swing.DefaultListModel
import javax.swing.Icon
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private sealed interface SidebarRow {
    data class GroupHeader(
        val key: String,
        val label: String,
        val count: Int,
        val collapsed: Boolean,
    ) : SidebarRow

    data class TaskRow(val task: AgentTask) : SidebarRow
}

class OpenAirToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val taskManager = project.service<TaskManager>()
        val editorService = project.service<OpenAirEditorService>()

        // Put compact icon-only actions directly in the CLion tool window header, matching OpenIDEA:
        //   OpenAir           +  ⚙  ⋮  —
        val newTaskAction = object : DumbAwareAction("New Task", "Start a new OpenAir task", AllIcons.General.Add) {
            override fun actionPerformed(e: AnActionEvent) {
                editorService.openNewTask()
            }
        }
        val settingsAction = object : DumbAwareAction("Settings", "Open OpenAir settings", AllIcons.General.Settings) {
            override fun actionPerformed(e: AnActionEvent) {
                ShowSettingsUtil.getInstance()
                    .showSettingsDialog(project, OpenAirSettingsConfigurable::class.java)
            }
        }
        val importAction = object : DumbAwareAction("Import Session…", "Import an external ACP session", AllIcons.ToolbarDecorator.Import) {
            override fun actionPerformed(e: AnActionEvent) {
                ImportSessionsDialog(project).show()
            }
        }
        val moreAction = object : DumbAwareAction("More", "More actions", AllIcons.Actions.More) {
            override fun actionPerformed(e: AnActionEvent) {
                val group = DefaultActionGroup(importAction, newTaskAction, settingsAction)
                val popup = JBPopupFactory.getInstance().createActionGroupPopup(
                    null,
                    group,
                    e.dataContext,
                    JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,
                    true,
                )
                val comp = e.inputEvent?.component
                if (comp != null) {
                    popup.showUnderneathOf(comp)
                } else {
                    popup.showInFocusCenter()
                }
            }
        }
        toolWindow.setTitleActions(listOf(newTaskAction, settingsAction, moreAction))

        val root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(6, 8, 8, 8)
            background = UIUtil.getPanelBackground()
        }

        // Sleek borderless rounded search field matching OpenIDEA's "搜索任务"
        val searchInput = JBTextField().apply {
            emptyText.text = "搜索任务"
            isOpaque = false
            border = JBUI.Borders.empty(6, 6, 6, 8)
            font = JBUI.Fonts.label()
        }
        val searchWrap = object : JBPanel<JBPanel<*>>(BorderLayout()) {
            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = searchSurfaceColor()
                val arc = JBUI.scale(10)
                g2.fillRoundRect(0, 0, width, height, arc, arc)
                g2.dispose()
                super.paintComponent(g)
            }
        }.apply {
            isOpaque = false
            border = JBUI.Borders.empty(0, 4)
            add(JBLabel(AllIcons.Actions.Search).apply {
                border = JBUI.Borders.emptyLeft(6)
            }, BorderLayout.WEST)
            add(searchInput, BorderLayout.CENTER)
        }
        // Clean outer spacing around the pill search bar
        val searchContainer = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(0, 2, 8, 2)
            add(searchWrap, BorderLayout.CENTER)
        }

        val listModel = DefaultListModel<SidebarRow>()
        val collapsedGroups = mutableSetOf<String>()
        val providerNames = ProviderRegistry.listSpecs().associate { it.id to it.name }
        val renderer = SidebarCellRenderer(providerNames)

        val list = JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = renderer
            background = UIUtil.getPanelBackground()
            border = JBUI.Borders.empty(2, 0)
            emptyText.text = "暂无任务，点击右上角 + 开始"
        }

        fun rebuildList() {
            val selectedId = (list.selectedValue as? SidebarRow.TaskRow)?.task?.id
            val q = searchInput.text.trim().lowercase()
            val all = taskManager.listTasks()

            val filtered = all.filter { task ->
                q.isEmpty() ||
                    task.title.lowercase().contains(q) ||
                    task.provider.lowercase().contains(q) ||
                    (task.model?.lowercase()?.contains(q) == true)
            }

            listModel.clear()
            val groups = listOf(
                Triple("pinned", "已置顶", filtered.filter { it.pinned && it.status != AgentStatus.ARCHIVED }),
                Triple("needsInput", "待处理", filtered.filter { !it.pinned && it.status == AgentStatus.NEEDS_INPUT }),
                Triple("failed", "失败", filtered.filter { !it.pinned && (it.status == AgentStatus.FAILED || it.status == AgentStatus.LIMITED) }),
                Triple("running", "进行中", filtered.filter { !it.pinned && (it.status == AgentStatus.STARTING || it.status == AgentStatus.RUNNING) }),
                Triple("ready", "待审阅", filtered.filter { !it.pinned && it.status == AgentStatus.READY }),
                Triple("archived", "已归档", filtered.filter { it.status == AgentStatus.ARCHIVED }),
            )
            var restoreIdx = -1
            for ((key, label, rows) in groups) {
                if (rows.isEmpty()) continue
                val collapsed = key in collapsedGroups
                listModel.addElement(SidebarRow.GroupHeader(key, label, rows.size, collapsed))
                if (collapsed) continue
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
            menu.add(JMenuItem("打开").apply {
                addActionListener { editorService.openSession(task.id, task.title) }
            })
            menu.add(JMenuItem("重命名…").apply {
                addActionListener {
                    val renamed = Messages.showInputDialog(
                        project,
                        "输入新的会话标题：",
                        "重命名会话",
                        null,
                        task.title,
                        null,
                    )
                    if (!renamed.isNullOrBlank()) {
                        taskManager.renameTask(task.id, renamed)
                    }
                }
            })
            menu.add(JMenuItem(if (task.pinned) "取消置顶" else "置顶").apply {
                addActionListener { taskManager.setPinned(task.id, !task.pinned) }
            })
            if (!task.status.isBusy()) {
                val isArchived = task.status == AgentStatus.ARCHIVED
                menu.add(JMenuItem(if (isArchived) "取消归档" else "归档").apply {
                    addActionListener { taskManager.setArchived(task.id, !isArchived) }
                })
            }
            menu.addSeparator()
            menu.add(JMenuItem("删除…").apply {
                addActionListener {
                    val answer = Messages.showYesNoDialog(
                        project,
                        "确定删除会话 \"${task.title}\"？",
                        "删除会话",
                        Messages.getWarningIcon(),
                    )
                    if (answer == Messages.YES) {
                        taskManager.deleteTask(task.id)
                    }
                }
            })
            menu.show(component, x, y)
        }

        searchInput.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                rebuildList()
            }
        })

        val mouseHandler = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val idx = list.locationToIndex(e.point)
                if (idx < 0 || list.getCellBounds(idx, idx)?.contains(e.point) != true) return
                when (val row = listModel.getElementAt(idx)) {
                    is SidebarRow.GroupHeader -> {
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            if (row.key in collapsedGroups) {
                                collapsedGroups.remove(row.key)
                            } else {
                                collapsedGroups.add(row.key)
                            }
                            rebuildList()
                        }
                    }

                    is SidebarRow.TaskRow -> {
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            editorService.openSession(row.task.id, row.task.title)
                        }
                    }
                }
            }

            override fun mouseMoved(e: MouseEvent) {
                val idx = list.locationToIndex(e.point)
                val over = if (idx >= 0 && list.getCellBounds(idx, idx)?.contains(e.point) == true) idx else -1
                if (renderer.hoveredIndex != over) {
                    renderer.hoveredIndex = over
                    list.cursor = if (over >= 0) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
                    list.repaint()
                }
            }

            override fun mouseExited(e: MouseEvent) {
                if (renderer.hoveredIndex != -1) {
                    renderer.hoveredIndex = -1
                    list.cursor = Cursor.getDefaultCursor()
                    list.repaint()
                }
            }

            override fun mousePressed(e: MouseEvent) = maybeShowPopup(e)
            override fun mouseReleased(e: MouseEvent) = maybeShowPopup(e)

            private fun maybeShowPopup(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val idx = list.locationToIndex(e.point)
                if (idx < 0) return
                val row = listModel.getElementAt(idx) as? SidebarRow.TaskRow ?: return
                list.selectedIndex = idx
                showTaskMenu(list, e.x, e.y, row.task)
            }
        }
        list.addMouseListener(mouseHandler)
        list.addMouseMotionListener(mouseHandler)

        val listener = object : TaskManagerListener {
            override fun onTasksChanged() {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) rebuildList()
                }
            }
        }
        taskManager.addListener(listener)
        rebuildList()

        root.add(searchContainer, BorderLayout.NORTH)
        root.add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
            viewport.background = UIUtil.getPanelBackground()
        }, BorderLayout.CENTER)

        val content = ContentFactory.getInstance().createContent(root, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

private class SidebarCellRenderer(
    private val providerNames: Map<String, String>,
) : ListCellRenderer<SidebarRow> {
    var hoveredIndex: Int = -1

    override fun getListCellRendererComponent(
        list: JList<out SidebarRow>,
        value: SidebarRow,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean,
    ): Component = when (value) {
        is SidebarRow.GroupHeader -> {
            val hovered = index == hoveredIndex
            RoundedRowPanel(
                bgColor = if (hovered) hoverRowColor() else null,
                arc = JBUI.scale(6),
            ).apply {
                layout = BorderLayout(JBUI.scale(6), 0)
                border = JBUI.Borders.empty(7, 8, 5, 8)
                val left = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(JBLabel(ChevronIcon(expanded = !value.collapsed)), BorderLayout.WEST)
                    val title = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(6), 0)).apply {
                        isOpaque = false
                        add(JBLabel(value.label).apply {
                            foreground = UIUtil.getLabelForeground()
                            font = JBUI.Fonts.label()
                        }, BorderLayout.WEST)
                        add(JBLabel(value.count.toString()).apply {
                            foreground = UIUtil.getContextHelpForeground()
                            font = JBUI.Fonts.smallFont()
                        }, BorderLayout.CENTER)
                    }
                    add(title, BorderLayout.CENTER)
                }
                add(left, BorderLayout.WEST)
            }
        }

        is SidebarRow.TaskRow -> {
            val task = value.task
            val hovered = index == hoveredIndex
            val bgColor = when {
                isSelected -> selectedRowColor()
                hovered -> hoverRowColor()
                else -> null
            }
            val fg = UIUtil.getLabelForeground()
            val muted = UIUtil.getContextHelpForeground()
            val statusColor = statusDotColor(task.status)

            RoundedRowPanel(bgColor = bgColor, arc = JBUI.scale(8)).apply {
                layout = BorderLayout(JBUI.scale(8), 0)
                border = JBUI.Borders.empty(6, 12, 6, 10)
                toolTipText = "${providerNames[task.provider] ?: task.provider} · ${task.title}"

                val lead = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), 0)).apply {
                    isOpaque = false
                    if (statusColor != null) {
                        add(JBLabel(DotIcon(statusColor, JBUI.scale(6))), BorderLayout.WEST)
                    } else if (task.unread) {
                        add(JBLabel(DotIcon(JBUI.CurrentTheme.Link.Foreground.ENABLED, JBUI.scale(5))), BorderLayout.WEST)
                    }
                    add(JBLabel(vendorIcon(task.provider)), BorderLayout.CENTER)
                }
                add(lead, BorderLayout.WEST)

                add(JBLabel(task.title).apply {
                    foreground = fg
                    font = if (task.unread) JBUI.Fonts.label().asBold() else JBUI.Fonts.label()
                }, BorderLayout.CENTER)

                add(JBLabel(relativeAge(task.updatedMs)).apply {
                    foreground = muted
                    font = JBUI.Fonts.smallFont()
                }, BorderLayout.EAST)
            }
        }
    }

    private fun statusDotColor(status: AgentStatus): Color? = when (status) {
        AgentStatus.NEEDS_INPUT -> JBColor(Color(0x9a6700), Color(0xd29922))
        AgentStatus.FAILED, AgentStatus.LIMITED -> JBColor(Color(0xcf222e), Color(0xf85149))
        AgentStatus.STARTING, AgentStatus.RUNNING -> JBUI.CurrentTheme.Link.Foreground.ENABLED
        else -> null
    }

    private fun relativeAge(updatedMs: Long): String {
        val diffSec = ((System.currentTimeMillis() - updatedMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> "now"
            diffSec < 3600 -> "${diffSec / 60}m"
            diffSec < 86400 -> "${diffSec / 3600}h"
            else -> "${diffSec / 86400}d"
        }
    }
}

private class RoundedRowPanel(
    private val bgColor: Color?,
    private val arc: Int,
) : JBPanel<JBPanel<*>>() {
    init {
        isOpaque = false
    }

    override fun paintComponent(g: Graphics) {
        if (bgColor != null) {
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = bgColor
            val padX = JBUI.scale(2)
            val padY = JBUI.scale(1)
            g2.fillRoundRect(padX, padY, width - padX * 2, height - padY * 2, arc, arc)
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

private fun blend(a: Color, b: Color, ratioB: Double): Color {
    val inv = 1.0 - ratioB
    return Color(
        (a.red * inv + b.red * ratioB).toInt().coerceIn(0, 255),
        (a.green * inv + b.green * ratioB).toInt().coerceIn(0, 255),
        (a.blue * inv + b.blue * ratioB).toInt().coerceIn(0, 255),
    )
}

private fun searchSurfaceColor(): Color {
    val bg = UIUtil.getPanelBackground()
    return if (StartupUiUtil.isDarkTheme) blend(bg, Color.WHITE, 0.05) else blend(bg, Color.BLACK, 0.04)
}

private fun selectedRowColor(): Color {
    val bg = UIUtil.getPanelBackground()
    return if (StartupUiUtil.isDarkTheme) blend(bg, Color.WHITE, 0.11) else blend(bg, Color.BLACK, 0.08)
}

private fun hoverRowColor(): Color {
    val bg = UIUtil.getPanelBackground()
    return if (StartupUiUtil.isDarkTheme) blend(bg, Color.WHITE, 0.06) else blend(bg, Color.BLACK, 0.04)
}

private class ChevronIcon(private val expanded: Boolean) : Icon {
    private val size = JBUI.scale(12)
    override fun getIconWidth(): Int = size
    override fun getIconHeight(): Int = size
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = UIUtil.getContextHelpForeground()
        g2.stroke = BasicStroke(JBUI.scale(1.3f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val cx = x + size / 2.0
        val cy = y + size / 2.0
        val d = size * 0.24
        val path = Path2D.Double()
        if (expanded) {
            path.moveTo(cx - d * 1.15, cy - d * 0.5)
            path.lineTo(cx, cy + d * 0.7)
            path.lineTo(cx + d * 1.15, cy - d * 0.5)
        } else {
            path.moveTo(cx - d * 0.5, cy - d * 1.15)
            path.lineTo(cx + d * 0.7, cy)
            path.lineTo(cx - d * 0.5, cy + d * 1.15)
        }
        g2.draw(path)
        g2.dispose()
    }
}

private class DotIcon(private val color: Color, private val diameter: Int) : Icon {
    override fun getIconWidth(): Int = diameter
    override fun getIconHeight(): Int = diameter
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = color
        g2.fillOval(x, y, diameter, diameter)
        g2.dispose()
    }
}

private fun vendorIcon(providerId: String): Icon = when {
    providerId.contains("claude") -> ClaudeStarburstIcon
    providerId.contains("codex") -> CodexRingIcon
    providerId.contains("antigravity") || providerId.contains("agy") -> AgySparkIcon
    else -> DefaultAgentIcon
}

private object ClaudeStarburstIcon : Icon {
    private val size = JBUI.scale(15)
    override fun getIconWidth(): Int = size
    override fun getIconHeight(): Int = size
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g2.color = Color(0xd97757)
        g2.stroke = BasicStroke(JBUI.scale(1.45f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val cx = x + size / 2.0
        val cy = y + size / 2.0
        val rInner = size * 0.08
        val rOuter = size * 0.42
        val rays = 10
        for (i in 0 until rays) {
            val angle = i * (2.0 * PI / rays) - PI / 2.0
            val r = if (i % 2 == 0) rOuter else rOuter * 0.86
            g2.draw(
                Line2D.Double(
                    cx + cos(angle) * rInner,
                    cy + sin(angle) * rInner,
                    cx + cos(angle) * r,
                    cy + sin(angle) * r,
                ),
            )
        }
        g2.dispose()
    }
}

private object CodexRingIcon : Icon {
    private val size = JBUI.scale(15)
    override fun getIconWidth(): Int = size
    override fun getIconHeight(): Int = size
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = UIUtil.getLabelForeground()
        g2.stroke = BasicStroke(JBUI.scale(1.4f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val pad = JBUI.scale(2)
        val d = size - pad * 2
        g2.drawOval(x + pad, y + pad, d, d)
        val cx = x + size / 2.0
        val cy = y + size / 2.0
        val half = size * 0.14
        g2.draw(Line2D.Double(cx - half, cy, cx + half, cy))
        g2.dispose()
    }
}

private object AgySparkIcon : Icon {
    private val size = JBUI.scale(15)
    override fun getIconWidth(): Int = size
    override fun getIconHeight(): Int = size
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = JBUI.CurrentTheme.Link.Foreground.ENABLED
        val cx = x + size / 2.0
        val cy = y + size / 2.0
        val r = size * 0.42
        val m = size * 0.14
        val p = Path2D.Double().apply {
            moveTo(cx, cy - r)
            quadTo(cx + m, cy - m, cx + r, cy)
            quadTo(cx + m, cy + m, cx, cy + r)
            quadTo(cx - m, cy + m, cx - r, cy)
            quadTo(cx - m, cy - m, cx, cy - r)
            closePath()
        }
        g2.fill(p)
        g2.dispose()
    }
}

private object DefaultAgentIcon : Icon {
    private val size = JBUI.scale(15)
    override fun getIconWidth(): Int = size
    override fun getIconHeight(): Int = size
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = UIUtil.getContextHelpForeground()
        val pad = JBUI.scale(3)
        g2.fillOval(x + pad, y + pad, size - pad * 2, size - pad * 2)
        g2.dispose()
    }
}
