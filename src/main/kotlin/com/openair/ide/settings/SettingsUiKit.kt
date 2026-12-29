package com.openair.ide.settings

import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.JBColor
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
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

object SettingsUiKit {
    val OK_FG: JBColor = JBColor(0x1a7f37, 0x3fb950)
    val WARN_FG: JBColor = JBColor(0x9a6700, 0xd29922)
    val ERR_FG: JBColor = JBColor(0xcf222e, 0xf85149)

    private val INFO_BG: JBColor = JBColor(Color(0xf6, 0xf8, 0xfa), Color(0x2b, 0x2d, 0x30))

    fun sectionSeparator(title: String): TitledSeparator = TitledSeparator(title)

    fun hintLabel(text: String): JBLabel = JBLabel("<html>$text</html>").apply {
        foreground = UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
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
}
