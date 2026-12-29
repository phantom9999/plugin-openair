package com.openair.ide.settings

import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.openair.acp.ProviderSpec
import com.openair.acp.ShellEnvResolver
import com.openair.session.TaskManager
import com.openair.settings.OpenAirSettings
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.datatransfer.StringSelection
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class BadgeTone {
    OK,
    WARN,
    ACCENT,
    MUTED,
}

object SettingsUiKit {
    val OK_FG: JBColor = JBColor(0x1a7f37, 0x3fb950)
    val WARN_FG: JBColor = JBColor(0x9a6700, 0xd29922)
    val ERR_FG: JBColor = JBColor(0xcf222e, 0xf85149)

    private val OK_BG: JBColor = JBColor(Color(0xda, 0xfb, 0xe1), Color(0x1c, 0x33, 0x24))
    private val OK_BORDER: JBColor = JBColor(Color(0xac, 0xe1, 0xb7), Color(0x2e, 0x5c, 0x3b))

    private val WARN_BG: JBColor = JBColor(Color(0xff, 0xf8, 0xc5), Color(0x3a, 0x2e, 0x18))
    private val WARN_BORDER: JBColor = JBColor(Color(0xd4, 0xa7, 0x2c), Color(0x7d, 0x5d, 0x1c))

    private val ACCENT_BG: JBColor = JBColor(Color(0xdd, 0xf4, 0xff), Color(0x1c, 0x2f, 0x4a))
    private val ACCENT_FG: JBColor = JBColor(0x0969da, 0x58a6ff)
    private val ACCENT_BORDER: JBColor = JBColor(Color(0x96, 0xcf, 0xff), Color(0x2e, 0x56, 0x8a))

    private val INFO_BG: JBColor = JBColor(Color(0xf6, 0xf8, 0xfa), Color(0x2b, 0x2d, 0x30))

    fun sectionSeparator(title: String): TitledSeparator = TitledSeparator(title)

    fun hintLabel(text: String): JBLabel = JBLabel("<html>$text</html>").apply {
        foreground = UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
    }

    fun badgeLabel(text: String, tone: BadgeTone): JBLabel {
        val (fg, bg, borderColor) = when (tone) {
            BadgeTone.OK -> Triple(OK_FG, OK_BG, OK_BORDER)
            BadgeTone.WARN -> Triple(WARN_FG, WARN_BG, WARN_BORDER)
            BadgeTone.ACCENT -> Triple(ACCENT_FG, ACCENT_BG, ACCENT_BORDER)
            BadgeTone.MUTED -> Triple(UIUtil.getContextHelpForeground(), INFO_BG, JBColor.border())
        }
        return JBLabel(text).apply {
            isOpaque = true
            foreground = fg
            background = bg
            font = JBUI.Fonts.smallFont()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(borderColor, 1, true),
                JBUI.Borders.empty(1, 6),
            )
        }
    }

    fun warningBanner(text: String): JBPanel<JBPanel<*>> = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = true
        background = WARN_BG
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(WARN_BORDER, 1, true),
            JBUI.Borders.empty(6, 10),
        )
        add(JBLabel(AllIcons.General.Warning), BorderLayout.WEST)
        add(
            JBLabel("<html>$text</html>").apply {
                foreground = UIUtil.getLabelForeground()
                font = JBUI.Fonts.smallFont()
            },
            BorderLayout.CENTER,
        )
    }

    fun errorBanner(
        text: String,
        actionText: String? = null,
        onAction: (() -> Unit)? = null,
    ): JBPanel<JBPanel<*>> = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = true
        background = JBColor(Color(0xff, 0xeb, 0xe9), Color(0x3b, 0x1e, 0x1e))
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(ERR_FG, 1, true),
            JBUI.Borders.empty(6, 10),
        )
        add(JBLabel(AllIcons.General.Error), BorderLayout.WEST)
        add(
            JBLabel("<html>$text</html>").apply {
                foreground = UIUtil.getLabelForeground()
                font = JBUI.Fonts.smallFont()
            },
            BorderLayout.CENTER,
        )
        if (!actionText.isNullOrBlank() && onAction != null) {
            add(
                JButton(actionText).apply {
                    addActionListener { onAction() }
                },
                BorderLayout.EAST,
            )
        }
    }

    fun infoBanner(
        text: String,
        actionText: String? = null,
        onAction: (() -> Unit)? = null,
    ): JBPanel<JBPanel<*>> = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = true
        background = INFO_BG
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(JBColor.border(), 1, true),
            JBUI.Borders.empty(6, 10),
        )
        add(JBLabel(AllIcons.General.Information), BorderLayout.WEST)
        add(
            JBLabel("<html>$text</html>").apply {
                foreground = UIUtil.getContextHelpForeground()
                font = JBUI.Fonts.smallFont()
            },
            BorderLayout.CENTER,
        )
        if (!actionText.isNullOrBlank() && onAction != null) {
            add(
                JButton(actionText).apply {
                    addActionListener { onAction() }
                },
                BorderLayout.EAST,
            )
        }
    }

    fun monoFont(sizeDelta: Int = 0): Font {
        val base = JBUI.Fonts.label().size + sizeDelta
        return Font(Font.MONOSPACED, Font.PLAIN, base.coerceAtLeast(10))
    }

    fun monospaceCopyRow(
        field: JBTextField,
        copyTooltip: String = "Copy to clipboard",
    ): JBPanel<JBPanel<*>> {
        field.isEditable = false
        field.font = monoFont()
        val copyBtn = JButton(AllIcons.Actions.Copy).apply {
            toolTipText = copyTooltip
            isFocusable = true
            addActionListener {
                copyToClipboard(field.text)
            }
        }
        return JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), 0)).apply {
            add(field, BorderLayout.CENTER)
            add(copyBtn, BorderLayout.EAST)
        }
    }

    fun copyToClipboard(text: String) {
        CopyPasteManager.getInstance().setContents(StringSelection(text))
    }

    fun monogramIcon(name: String, sizePx: Int = 24): Icon {
        val scaled = JBUI.scale(sizePx)
        val palette = listOf(
            Color(0x6e, 0x44, 0x9c),
            Color(0xc4, 0x3b, 0x2b),
            Color(0x28, 0x70, 0xb8),
            Color(0x2b, 0x80, 0x5c),
            Color(0xb8, 0x6b, 0x1c),
            Color(0x46, 0x5a, 0x8a),
            Color(0x8e, 0x3d, 0x63),
        )
        val bg = palette[(name.hashCode() and Int.MAX_VALUE) % palette.size]
        val initials = name.trim()
            .split(Regex("[-_\\s]+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { name.take(2).uppercase() }
        return object : Icon {
            override fun getIconWidth(): Int = scaled
            override fun getIconHeight(): Int = scaled
            override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                val g2 = g.create() as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g2.color = bg
                val arc = (scaled * 0.24).toInt().coerceAtLeast(4)
                g2.fillRoundRect(x, y, scaled, scaled, arc, arc)
                g2.color = Color.WHITE
                val fontSize = (scaled * 0.42f).toInt().coerceAtLeast(8)
                g2.font = Font(Font.SANS_SERIF, Font.BOLD, fontSize)
                val fm = g2.fontMetrics
                val tx = x + (scaled - fm.stringWidth(initials)) / 2
                val ty = y + (scaled - fm.height) / 2 + fm.ascent
                g2.drawString(initials, tx, ty)
                g2.dispose()
            }
        }
    }

    fun togglePillButton(
        isOn: Boolean,
        enabled: Boolean = true,
        onToggle: () -> Unit,
    ): JButton = JButton(if (isOn) "ON" else "OFF").apply {
        isEnabled = enabled
        isOpaque = true
        isContentAreaFilled = true
        isFocusPainted = false
        foreground = if (isOn) Color.WHITE else UIUtil.getContextHelpForeground()
        background = if (isOn) {
            JBColor(Color(0x2e, 0x8b, 0x57), Color(0x3a, 0x7d, 0x4c))
        } else {
            JBColor(Color(0xe5, 0xe7, 0xeb), Color(0x3c, 0x3f, 0x41))
        }
        font = JBUI.Fonts.smallFont().asBold()
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(
                if (isOn) JBColor(Color(0x25, 0x73, 0x47), Color(0x4b, 0x99, 0x60)) else JBColor.border(),
                1,
                true,
            ),
            JBUI.Borders.empty(2, 10),
        )
        addActionListener { onToggle() }
    }

    fun statusDotIcon(color: Color, sizePx: Int = 8): Icon {
        val scaled = JBUI.scale(sizePx)
        return object : Icon {
            override fun getIconWidth(): Int = scaled
            override fun getIconHeight(): Int = scaled
            override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                val g2 = g.create() as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = color
                g2.fillOval(x, y, scaled, scaled)
                g2.dispose()
            }
        }
    }

    fun agentVendorIcon(providerId: String, sizePx: Int = 16): Icon {
        val scaled = JBUI.scale(sizePx)
        val lower = providerId.lowercase()
        return when {
            lower.contains("claude") -> object : Icon {
                override fun getIconWidth(): Int = scaled
                override fun getIconHeight(): Int = scaled
                override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                    val g2 = g.create() as Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
                    g2.color = Color(0xd9, 0x77, 0x57)
                    val strokeWidth = (scaled * 0.11f).coerceAtLeast(1.3f)
                    g2.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    val cx = x + scaled / 2.0
                    val cy = y + scaled / 2.0
                    val rInner = scaled * 0.08
                    val rOuter = scaled * 0.42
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
            lower.contains("codex") -> object : Icon {
                override fun getIconWidth(): Int = scaled
                override fun getIconHeight(): Int = scaled
                override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                    val g2 = g.create() as Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = UIUtil.getLabelForeground()
                    val strokeWidth = (scaled * 0.095f).coerceAtLeast(1.3f)
                    g2.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    val pad = (scaled * 0.12).toInt().coerceAtLeast(1)
                    val d = scaled - pad * 2
                    g2.drawOval(x + pad, y + pad, d, d)
                    val cx = x + scaled / 2.0
                    val cy = y + scaled / 2.0
                    val half = scaled * 0.16
                    g2.draw(Line2D.Double(cx - half, cy, cx + half, cy))
                    g2.draw(Line2D.Double(cx - half * 0.65, cy - half * 0.85, cx + half * 0.65, cy + half * 0.85))
                    g2.draw(Line2D.Double(cx - half * 0.65, cy + half * 0.85, cx + half * 0.65, cy - half * 0.85))
                    g2.dispose()
                }
            }
            lower.contains("antigravity") || lower.contains("agy") -> object : Icon {
                override fun getIconWidth(): Int = scaled
                override fun getIconHeight(): Int = scaled
                override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                    val g2 = g.create() as Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = UIUtil.getLabelForeground()
                    val w = scaled.toDouble()
                    val h = scaled.toDouble()
                    val arch = Path2D.Double().apply {
                        moveTo(x + w * 0.16, y + h * 0.86)
                        curveTo(x + w * 0.30, y + h * 0.16, x + w * 0.44, y + h * 0.12, x + w * 0.50, y + h * 0.12)
                        curveTo(x + w * 0.56, y + h * 0.12, x + w * 0.70, y + h * 0.16, x + w * 0.84, y + h * 0.86)
                        lineTo(x + w * 0.68, y + h * 0.86)
                        curveTo(x + w * 0.60, y + h * 0.58, x + w * 0.40, y + h * 0.58, x + w * 0.32, y + h * 0.86)
                        closePath()
                    }
                    g2.fill(arch)
                    g2.dispose()
                }
            }
            else -> object : Icon {
                override fun getIconWidth(): Int = scaled
                override fun getIconHeight(): Int = scaled
                override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
                    val g2 = g.create() as Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = UIUtil.getContextHelpForeground()
                    val pad = (scaled * 0.18).toInt().coerceAtLeast(2)
                    g2.fillOval(x + pad, y + pad, scaled - pad * 2, scaled - pad * 2)
                    g2.dispose()
                }
            }
        }
    }

    fun leftRow(vararg components: JComponent): JBPanel<JBPanel<*>> =
        JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            components.forEach { add(it) }
        }

    fun currentProject(component: JComponent?): Project? {
        if (component != null) {
            val ctx = DataManager.getInstance().getDataContext(component)
            CommonDataKeys.PROJECT.getData(ctx)?.let { return it }
        }
        return ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
    }

    fun notifySettingsApplied(refreshProviders: Boolean = false) {
        OpenAirSettings.notifyChanged()
        if (refreshProviders) {
            ShellEnvResolver.refresh()
            for (project in ProjectManager.getInstance().openProjects) {
                if (!project.isDisposed) {
                    project.service<TaskManager>().refreshProviders()
                }
            }
        }
    }

    fun openLoginInTerminal(parent: JComponent?, spec: ProviderSpec) {
        val cmd = spec.loginCommandString().ifBlank { spec.loginHint }
        if (cmd.isBlank()) return
        val project = currentProject(parent)
        if (project != null && tryRunInTerminal(project, "OpenAir Login (${spec.name})", cmd)) {
            return
        }
        copyToClipboard(cmd)
        Messages.showInfoMessage(
            project,
            "Run the following command in a terminal (copied to clipboard):\n\n$cmd",
            "Sign in to ${spec.name}",
        )
    }

    private fun tryRunInTerminal(project: Project, tabName: String, command: String): Boolean = try {
        val managerClass = Class.forName("org.jetbrains.plugins.terminal.TerminalToolWindowManager")
        val getInstance = managerClass.getMethod("getInstance", Project::class.java)
        val manager = getInstance.invoke(null, project)
        val createShell = managerClass.getMethod(
            "createLocalShellWidget",
            String::class.java,
            String::class.java,
        )
        val widget = createShell.invoke(manager, project.basePath, tabName)
        val execute = widget.javaClass.getMethod("executeCommand", String::class.java)
        ApplicationManager.getApplication().invokeLater {
            runCatching { execute.invoke(widget, command) }
        }
        true
    } catch (_: Throwable) {
        false
    }
}
