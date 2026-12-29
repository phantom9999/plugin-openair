package com.openair.ide.settings

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.openair.settings.OpenAirSettings
import java.awt.BorderLayout
import javax.swing.JComponent

/**
 * Child settings page "常规" (General), aligned with OpenIDEA's Settings › Agents › General layout.
 */
class OpenAirGeneralConfigurable : SearchableConfigurable {
    private val settings = OpenAirSettings.instanceOrNull() ?: OpenAirSettings()

    private val idleSpinner = JBIntSpinner(5, 0, 1440, 1)

    private val sendWithCombo = ComboBox(
        arrayOf(
            "Enter（Shift+Enter 换行）",
            "Cmd/Ctrl+Enter（Enter 换行）",
        ),
    )

    private val toolCallsCombo = ComboBox(
        arrayOf(
            "按步骤分组折叠",
            "始终平铺展开",
        ),
    )

    private val thinkingCombo = ComboBox(
        arrayOf(
            "自动（思考时展开）",
            "始终展开",
            "隐藏",
        ),
    )

    private val expandToolOutputCheck = JBCheckBox("默认展开工具输出")
    private val fitWindowWidthCheck = JBCheckBox("适应窗口宽度")
    private val showContextUsageCheck = JBCheckBox("显示上下文窗口用量")
    private val showCostCheck = JBCheckBox("显示会话费用")

    override fun getId(): String = "com.openair.settings.general"

    override fun getDisplayName(): String = "常规"

    override fun createComponent(): JComponent {
        val idleRow = SettingsUiKit.leftRow(idleSpinner, JBLabel("分钟"))

        val form = FormBuilder.createFormBuilder()
            .addComponent(SettingsUiKit.sectionSeparator("会话恢复"))
            .addLabeledComponent("空闲多久后停止可恢复智能体:", idleRow)
            .addComponentToRightColumn(
                SettingsUiKit.hintLabel(
                    "可恢复智能体将在发送下一条消息时自动重启。设为 0 表示保持运行直至关闭。",
                ),
            )
            .addVerticalGap(JBUI.scale(10))
            .addComponent(SettingsUiKit.sectionSeparator("发送"))
            .addLabeledComponent("发送消息快捷键:", sendWithCombo)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(SettingsUiKit.sectionSeparator("对话与显示"))
            .addLabeledComponent("工具调用:", toolCallsCombo)
            .addLabeledComponent("思考过程:", thinkingCombo)
            .addComponent(expandToolOutputCheck)
            .addComponent(fitWindowWidthCheck)
            .addVerticalGap(JBUI.scale(10))
            .addComponent(SettingsUiKit.sectionSeparator("会话信息"))
            .addComponent(showContextUsageCheck)
            .addComponent(showCostCheck)
            .addComponentToRightColumn(
                SettingsUiKit.hintLabel(
                    "当智能体上报费用时，在上下文窗口弹层中展示。",
                ),
            )
            .addComponentFillVertically(JBPanel<JBPanel<*>>(), 0)
            .panel.apply {
                border = JBUI.Borders.empty(10, 14)
            }

        reset()
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            add(
                JBScrollPane(form).apply {
                    border = JBUI.Borders.empty()
                },
                BorderLayout.CENTER,
            )
        }
    }

    override fun isModified(): Boolean {
        val s = settings.state
        if (s.idleReleaseMinutes != idleSpinner.number) return true
        if (normalizeSendWith(s.sendWith) != selectedSendWith()) return true
        if (normalizeToolCalls(s.toolCallsDisplay) != selectedToolCalls()) return true
        if (normalizeThinking(s.thinkingDisplay) != selectedThinking()) return true
        if (s.expandToolOutput != expandToolOutputCheck.isSelected) return true
        if (s.fitWindowWidth != fitWindowWidthCheck.isSelected) return true
        if (s.showContextUsage != showContextUsageCheck.isSelected) return true
        if (s.showCost != showCostCheck.isSelected) return true
        return false
    }

    override fun apply() {
        val s = settings.state
        s.idleReleaseMinutes = idleSpinner.number.coerceIn(0, 1440)
        s.sendWith = selectedSendWith()
        s.toolCallsDisplay = selectedToolCalls()
        s.thinkingDisplay = selectedThinking()
        s.expandToolOutput = expandToolOutputCheck.isSelected
        s.fitWindowWidth = fitWindowWidthCheck.isSelected
        s.showContextUsage = showContextUsageCheck.isSelected
        s.showCost = showCostCheck.isSelected
        SettingsUiKit.notifySettingsApplied(refreshProviders = false)
    }

    override fun reset() {
        val s = settings.state
        idleSpinner.number = s.idleReleaseMinutes.coerceIn(0, 1440)
        sendWithCombo.selectedIndex = if (normalizeSendWith(s.sendWith) == OpenAirSettings.SEND_MOD_ENTER) 1 else 0
        toolCallsCombo.selectedIndex = if (normalizeToolCalls(s.toolCallsDisplay) == OpenAirSettings.TOOL_CALLS_EXPANDED) 1 else 0
        thinkingCombo.selectedIndex = when (normalizeThinking(s.thinkingDisplay)) {
            OpenAirSettings.THINKING_EXPANDED -> 1
            OpenAirSettings.THINKING_HIDDEN -> 2
            else -> 0
        }
        expandToolOutputCheck.isSelected = s.expandToolOutput
        fitWindowWidthCheck.isSelected = s.fitWindowWidth
        showContextUsageCheck.isSelected = s.showContextUsage
        showCostCheck.isSelected = s.showCost
    }

    private fun selectedSendWith(): String =
        if (sendWithCombo.selectedIndex == 1) OpenAirSettings.SEND_MOD_ENTER else OpenAirSettings.SEND_ENTER

    private fun selectedToolCalls(): String =
        if (toolCallsCombo.selectedIndex == 1) OpenAirSettings.TOOL_CALLS_EXPANDED else OpenAirSettings.TOOL_CALLS_GROUPED

    private fun selectedThinking(): String = when (thinkingCombo.selectedIndex) {
        1 -> OpenAirSettings.THINKING_EXPANDED
        2 -> OpenAirSettings.THINKING_HIDDEN
        else -> OpenAirSettings.THINKING_AUTO
    }

    private fun normalizeSendWith(raw: String): String =
        if (raw == OpenAirSettings.SEND_MOD_ENTER) OpenAirSettings.SEND_MOD_ENTER else OpenAirSettings.SEND_ENTER

    private fun normalizeToolCalls(raw: String): String =
        if (raw == OpenAirSettings.TOOL_CALLS_EXPANDED) OpenAirSettings.TOOL_CALLS_EXPANDED else OpenAirSettings.TOOL_CALLS_GROUPED

    private fun normalizeThinking(raw: String): String = when (raw) {
        OpenAirSettings.THINKING_EXPANDED -> OpenAirSettings.THINKING_EXPANDED
        OpenAirSettings.THINKING_HIDDEN -> OpenAirSettings.THINKING_HIDDEN
        else -> OpenAirSettings.THINKING_AUTO
    }
}
