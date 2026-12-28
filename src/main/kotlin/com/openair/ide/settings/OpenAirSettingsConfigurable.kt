package com.openair.ide.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.openair.acp.ProviderRegistry
import com.openair.acp.ProviderSpec
import com.openair.acp.ShellEnvResolver
import com.openair.session.TaskManager
import com.openair.settings.OpenAirSettings
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import javax.swing.JButton
import javax.swing.JComponent

class OpenAirSettingsConfigurable : SearchableConfigurable {
    private val settings = OpenAirSettings.instanceOrNull() ?: OpenAirSettings()
    private val approvalCombo = ComboBox(arrayOf("Ask for approval", "Bypass approvals"))
    private val idleSpinner = JBIntSpinner(5, 0, 1440, 1)

    private class ProviderFields(
        val spec: ProviderSpec,
        val statusLabel: JBLabel,
        val executableField: JBTextField,
        val extraArgsField: JBTextField,
        val envArea: JBTextArea,
    )

    private val providerFields = mutableListOf<ProviderFields>()
    private val mcpArea = JBTextArea(10, 50).apply {
        lineWrap = false
        emptyText.text = """{ "mcpServers": { "my-server": { "command": "npx", "args": ["-y", "..."] } } }"""
    }
    private var rootPanel: JBPanel<JBPanel<*>>? = null

    override fun getId(): String = "com.openair.settings"

    override fun getDisplayName(): String = "OpenAir"

    override fun createComponent(): JComponent {
        providerFields.clear()
        val generalPanel = FormBuilder.createFormBuilder()
            .addLabeledComponent("Default approval mode:", approvalCombo)
            .addLabeledComponent("Idle release timeout (minutes, 0 = off):", idleSpinner)
            .addComponentFillVertically(JBPanel<JBPanel<*>>(), 0)
            .panel.apply {
                border = JBUI.Borders.empty(8, 12)
            }

        val tabs = JBTabbedPane()
        for (spec in ProviderRegistry.listSpecs()) {
            val statusLabel = JBLabel()
            val exeField = JBTextField().apply {
                emptyText.text = "Auto-detect (${spec.command})"
            }
            val argsField = JBTextField().apply {
                emptyText.text = "Optional extra args (space-separated)"
            }
            val envArea = JBTextArea(4, 40).apply {
                lineWrap = true
                emptyText.text = "KEY=value (one per line or separated by ';')"
            }
            val fields = ProviderFields(spec, statusLabel, exeField, argsField, envArea)
            providerFields.add(fields)

            val loginBtn = JButton("Open Login in Terminal…").apply {
                addActionListener { openLoginInTerminal(spec) }
            }
            val actionRow = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                add(loginBtn)
            }

            val form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Status:", statusLabel)
                .addLabeledComponent("Default command:", JBLabel(spec.displayCommand()))
                .addLabeledComponent("Custom executable:", exeField)
                .addLabeledComponent("Extra arguments:", argsField)
                .addLabeledComponent("Environment variables:", JBScrollPane(envArea))
                .addLabeledComponent("Sign in:", actionRow)
                .addComponentFillVertically(JBPanel<JBPanel<*>>(), 0)
                .panel.apply {
                    border = JBUI.Borders.empty(10, 12)
                }
            tabs.addTab(spec.name, form)
        }

        val validateBtn = JButton("Validate JSON").apply {
            addActionListener {
                val err = OpenAirSettings.validateMcpServersJson(mcpArea.text)
                if (err == null) {
                    Messages.showInfoMessage(rootPanel, "MCP servers JSON is valid.", "MCP Validation")
                } else {
                    Messages.showErrorDialog(rootPanel, err, "Invalid MCP JSON")
                }
            }
        }
        val mcpPanel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(8))).apply {
            border = JBUI.Borders.empty(10, 12)
            add(JBLabel("External MCP servers passed to ACP sessions (supports stdio command/args/env and http url/headers):"), BorderLayout.NORTH)
            add(JBScrollPane(mcpArea), BorderLayout.CENTER)
            add(JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { add(validateBtn) }, BorderLayout.SOUTH)
        }
        tabs.addTab("MCP Servers", mcpPanel)

        val root = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(10))).apply {
            add(generalPanel, BorderLayout.NORTH)
            add(tabs, BorderLayout.CENTER)
        }
        rootPanel = root
        reset()
        return root
    }

    override fun isModified(): Boolean {
        val state = settings.state
        val chosenApproval = if (approvalCombo.selectedIndex == 1) {
            OpenAirSettings.APPROVAL_BYPASS
        } else {
            OpenAirSettings.APPROVAL_ASK
        }
        if (state.defaultApprovalMode != chosenApproval) return true
        if (state.idleReleaseMinutes != idleSpinner.number) return true
        if (state.mcpServersJson.trim() != mcpArea.text.trim()) return true

        for (pf in providerFields) {
            val saved = state.providers[pf.spec.id] ?: OpenAirSettings.ProviderOverrideState()
            if (pf.executableField.text.trim() != saved.customExecutable.trim()) return true
            if (pf.extraArgsField.text.trim() != saved.extraArgs.trim()) return true
            if (pf.envArea.text.trim() != saved.envText.trim()) return true
        }
        return false
    }

    override fun apply() {
        val state = settings.state
        state.defaultApprovalMode = if (approvalCombo.selectedIndex == 1) {
            OpenAirSettings.APPROVAL_BYPASS
        } else {
            OpenAirSettings.APPROVAL_ASK
        }
        state.idleReleaseMinutes = idleSpinner.number.coerceIn(0, 1440)
        state.mcpServersJson = mcpArea.text.trim()
        for (pf in providerFields) {
            val ov = state.providers.getOrPut(pf.spec.id) { OpenAirSettings.ProviderOverrideState() }
            ov.customExecutable = pf.executableField.text.trim()
            ov.extraArgs = pf.extraArgsField.text.trim()
            ov.envText = pf.envArea.text.trim()
        }
        ShellEnvResolver.refresh()
        updateStatusLabels()
        for (project in ProjectManager.getInstance().openProjects) {
            if (!project.isDisposed) {
                project.service<TaskManager>().refreshProviders()
            }
        }
    }

    override fun reset() {
        val state = settings.state
        approvalCombo.selectedIndex = if (state.defaultApprovalMode == OpenAirSettings.APPROVAL_BYPASS) 1 else 0
        idleSpinner.number = state.idleReleaseMinutes.coerceIn(0, 1440)
        mcpArea.text = state.mcpServersJson
        for (pf in providerFields) {
            val saved = state.providers[pf.spec.id] ?: OpenAirSettings.ProviderOverrideState()
            pf.executableField.text = saved.customExecutable
            pf.extraArgsField.text = saved.extraArgs
            pf.envArea.text = saved.envText
        }
        updateStatusLabels()
    }

    private fun updateStatusLabels() {
        val latest = ProviderRegistry.listSpecs().associateBy { it.id }
        for (pf in providerFields) {
            val spec = latest[pf.spec.id] ?: pf.spec
            val found = ProviderRegistry.findInstalledExecutable(spec)
            if (found != null) {
                pf.statusLabel.text = "Found: $found"
                pf.statusLabel.foreground = JBColor(0x1a7f37, 0x3fb950)
            } else {
                val hint = spec.installHint.ifBlank { spec.loginHint }
                pf.statusLabel.text = "Not found on PATH (${spec.command}). $hint"
                pf.statusLabel.foreground = JBColor(0x9a6700, 0xd29922)
            }
        }
    }

    private fun openLoginInTerminal(spec: ProviderSpec) {
        val cmd = spec.loginCommandString().ifBlank { spec.loginHint }
        val project = currentProject()
        if (project != null && tryRunInTerminal(project, "OpenAir Login (${spec.name})", cmd)) {
            return
        }
        CopyPasteManager.getInstance().setContents(StringSelection(cmd))
        Messages.showInfoMessage(
            project,
            "Run the following command in a terminal (copied to clipboard):\n\n$cmd",
            "Sign in to ${spec.name}",
        )
    }

    private fun currentProject(): Project? {
        val root = rootPanel
        if (root != null) {
            val ctx = DataManager.getInstance().getDataContext(root)
            CommonDataKeys.PROJECT.getData(ctx)?.let { return it }
        }
        return ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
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
