package com.openair.ide.bridge

import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.StartupUiUtil
import com.intellij.util.ui.UIUtil
import java.awt.Color

object ThemeSyncService {
    fun currentTheme(): ThemeTokens {
        val isDark = StartupUiUtil.isDarkTheme
        val scheme = EditorColorsManager.getInstance().globalScheme
        val panelBg: Color = UIUtil.getPanelBackground()
        val editorBg: Color = scheme.defaultBackground
        val fg: Color = UIUtil.getLabelForeground()
        val fgMuted: Color = UIUtil.getContextHelpForeground()
        val border: Color = JBColor.border()
        val accent: Color = JBUI.CurrentTheme.Link.Foreground.ENABLED
        val surface = if (isDark) {
            ThemeTokens.blend(panelBg, Color.WHITE, 0.04)
        } else {
            ThemeTokens.blend(panelBg, Color.WHITE, 0.65)
        }
        val surfaceHover = if (isDark) {
            ThemeTokens.blend(surface, Color.WHITE, 0.08)
        } else {
            ThemeTokens.blend(surface, Color.BLACK, 0.05)
        }
        val codeBg = ThemeTokens.blend(editorBg, fg, if (isDark) 0.05 else 0.03)
        val uiFont = JBUI.Fonts.label()
        val monoFamily = scheme.editorFontName.ifBlank { "JetBrains Mono" }
        val fontSize = uiFont.size.coerceIn(11, 18)

        return ThemeTokens(
            isDark = isDark,
            bg = ThemeTokens.colorToHex(panelBg),
            surface = ThemeTokens.colorToHex(surface),
            surfaceHover = ThemeTokens.colorToHex(surfaceHover),
            border = ThemeTokens.colorToHex(border),
            fg = ThemeTokens.colorToHex(fg),
            fgMuted = ThemeTokens.colorToHex(fgMuted),
            accent = ThemeTokens.colorToHex(accent),
            accentFg = "#ffffff",
            codeBg = ThemeTokens.colorToHex(codeBg),
            fontFamily = "\"${uiFont.family}\", -apple-system, BlinkMacSystemFont, \"Segoe UI\", sans-serif",
            monoFontFamily = "\"$monoFamily\", ui-monospace, SFMono-Regular, Menlo, monospace",
            fontSize = fontSize,
        )
    }

    fun subscribe(disposable: Disposable, onThemeChanged: (ThemeTokens) -> Unit) {
        val bus = ApplicationManager.getApplication().messageBus.connect(disposable)
        bus.subscribe(LafManagerListener.TOPIC, LafManagerListener {
            ApplicationManager.getApplication().invokeLater {
                onThemeChanged(currentTheme())
            }
        })
        bus.subscribe(EditorColorsManager.TOPIC, EditorColorsListener {
            ApplicationManager.getApplication().invokeLater {
                onThemeChanged(currentTheme())
            }
        })
    }
}
