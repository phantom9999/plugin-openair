package com.openair.ide.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ex.Settings
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import javax.swing.BorderFactory
import javax.swing.JComponent

/**
 * Root OpenAir settings page: displays a navigable list of OpenAir configuration sub-pages,
 * matching OpenIDEA's Agents settings tree.
 */
class OpenAirSettingsConfigurable : SearchableConfigurable {
    private data class SubPageEntry(
        val id: String,
        val title: String,
        val description: String,
    )

    private val subPages = listOf(
        SubPageEntry(
            id = "com.openair.settings.general",
            title = "常规",
            description = "会话恢复、空闲释放、发送快捷键、对话显示与会话信息。",
        ),
        SubPageEntry(
            id = "com.openair.settings.agents",
            title = "编程智能体",
            description = "管理 Claude Code、Codex 与 Google Antigravity 的 ACP 安装、版本探测、默认选项与启动参数。",
        ),
    )

    private var rootPanel: JBPanel<JBPanel<*>>? = null

    override fun getId(): String = "com.openair.settings"

    override fun getDisplayName(): String = "OpenAir"

    override fun createComponent(): JComponent {
        val headerTitle = JBLabel("OpenAir").apply {
            font = JBUI.Fonts.label(16f).asBold()
        }
        val headerDesc = SettingsUiKit.hintLabel(
            "选择下方配置子页，或在左侧设置树中直接展开 OpenAir 进行调整。",
        )

        val builder = FormBuilder.createFormBuilder()
            .addComponent(headerTitle)
            .addVerticalGap(JBUI.scale(4))
            .addComponent(headerDesc)
            .addVerticalGap(JBUI.scale(12))
            .addComponent(SettingsUiKit.sectionSeparator("配置子页"))
            .addVerticalGap(JBUI.scale(4))

        for (entry in subPages) {
            builder.addComponent(buildSubPageRow(entry))
        }

        builder.addComponentFillVertically(JBPanel<JBPanel<*>>(), 0)

        val content = builder.panel.apply {
            border = JBUI.Borders.empty(12, 16)
        }
        val root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            add(
                JBScrollPane(content).apply {
                    border = JBUI.Borders.empty()
                },
                BorderLayout.CENTER,
            )
        }
        rootPanel = root
        return root
    }

    private fun buildSubPageRow(entry: SubPageEntry): JBPanel<JBPanel<*>> {
        val link = ActionLink(entry.title) {
            navigateTo(entry.id)
        }.apply {
            font = JBUI.Fonts.label().asBold()
        }
        val desc = SettingsUiKit.hintLabel(entry.description)

        return JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(3))).apply {
            isOpaque = false
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIUtil.getBoundsColor()),
                JBUI.Borders.empty(8, 2),
            )
            add(link, BorderLayout.NORTH)
            add(desc, BorderLayout.CENTER)
        }
    }

    private fun navigateTo(configurableId: String) {
        val anchor = rootPanel ?: return
        val settingsDialog = Settings.KEY.getData(DataManager.getInstance().getDataContext(anchor)) ?: return
        val target = settingsDialog.find(configurableId) ?: return
        settingsDialog.select(target)
    }

    override fun isModified(): Boolean = false

    override fun apply() = Unit

    override fun reset() = Unit
}
