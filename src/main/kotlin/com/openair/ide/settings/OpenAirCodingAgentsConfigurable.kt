package com.openair.ide.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.openair.acp.AgentInstaller
import com.openair.acp.ModelDiscoveryService
import com.openair.acp.ProviderRegistry
import com.openair.acp.ProviderSpec
import com.openair.acp.ShellEnvResolver
import com.openair.settings.OpenAirSettings
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JProgressBar
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent

/**
 * Master-detail 编程智能体 settings page matching OpenIDEA's screenshots:
 * - Left pane: search box and `已安装` / `未安装` grouped list.
 * - Right pane: header with vendor icon + status dot + `安装` (when uninstalled), `ACP 版本` (no login section),
 *   `新任务` visibility & default options, `启动` command/executable/extraArgs/env.
 */
class OpenAirCodingAgentsConfigurable : SearchableConfigurable {
    private val settings = OpenAirSettings.instanceOrNull() ?: OpenAirSettings()

    private data class AgentDraft(
        val id: String,
        val isCustom: Boolean,
        val baseCommand: String,
        val baseArgs: List<String>,
        val commandAliases: List<String>,
        val installHint: String,
        val description: String,
        val hasFileOverride: Boolean,
        var name: String,
        var customExecutable: String,
        var extraArgs: String,
        var envText: String,
        var hidden: Boolean,
        val defaultOptions: MutableMap<String, String>,
    ) {
        fun effectiveCommand(resolvedPath: String? = null): String = ProviderRegistry.effectiveCommandPreview(
            baseCommand = baseCommand,
            baseArgs = baseArgs,
            customExecutable = customExecutable,
            extraArgs = extraArgs,
            resolvedExecutable = resolvedPath,
        )

        fun toSpec(): ProviderSpec {
            val exe = customExecutable.trim().ifEmpty { baseCommand }
            val extra = OpenAirSettings.parseArgs(extraArgs)
            val args = if (isCustom) extra else baseArgs + extra
            return ProviderSpec(
                id = id,
                name = name.trim().ifEmpty { id },
                command = exe,
                args = args,
                env = OpenAirSettings.parseEnv(envText),
                loginHint = "",
                loginCommand = emptyList(),
                commandAliases = if (isCustom) emptyList() else commandAliases,
                installHint = installHint,
                commandOverridden = isCustom || customExecutable.trim().isNotEmpty(),
                source = if (isCustom) "custom" else "builtin",
                hidden = hidden,
                hasFileOverride = hasFileOverride,
                description = description,
            )
        }
    }

    private sealed interface ListRow {
        data class Section(val header: String) : ListRow
        data class Item(val draft: AgentDraft) : ListRow
    }

    private sealed class ProbeState {
        data object Checking : ProbeState()
        data class Found(val path: String) : ProbeState()
        data object NotFound : ProbeState()
    }

    private data class OptionChoiceItem(val value: String, val label: String) {
        override fun toString(): String = label
    }

    private data class InstallProgress(
        @Volatile var message: String,
        val cancelled: AtomicBoolean = AtomicBoolean(false),
    )

    private val drafts = mutableListOf<AgentDraft>()
    private val probeStates = ConcurrentHashMap<String, ProbeState>()
    private val installing = ConcurrentHashMap<String, InstallProgress>()
    private val installErrors = ConcurrentHashMap<String, String>()
    private val probeGeneration = AtomicInteger(0)
    private val disposed = AtomicBoolean(false)
    private var loadingFields = false
    private var lastSelectedId: String? = null

    private val listModel = DefaultListModel<ListRow>()
    private val agentList = JBList(listModel)
    private val searchField = JBTextField().apply {
        emptyText.text = "搜索 Agent"
        putClientProperty("JTextField.Search.Icon", AllIcons.Actions.Search)
    }

    private var rootPanel: JBPanel<JBPanel<*>>? = null
    private val detailContainer = JBPanel<JBPanel<*>>(BorderLayout())
    private val emptyDetailLabel = JBLabel("请选择一个 Agent 查看或修改配置。").apply {
        foreground = UIUtil.getContextHelpForeground()
        horizontalAlignment = JBLabel.CENTER
    }

    override fun getId(): String = "com.openair.settings.agents"

    override fun getDisplayName(): String = "编程智能体"

    override fun createComponent(): JComponent {
        disposed.set(false)
        setupAgentList()

        searchField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                refilterList(keepSelectionId = selectedDraft()?.id ?: lastSelectedId)
            }
        })

        val searchRow = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), 0)).apply {
            border = JBUI.Borders.empty(0, 0, 8, 0)
            add(searchField, BorderLayout.CENTER)
        }

        val leftPane = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 8, 8, 6)
            add(searchRow, BorderLayout.NORTH)
            add(JBScrollPane(agentList), BorderLayout.CENTER)
        }

        val splitter = JBSplitter(false, 0.32f).apply {
            firstComponent = leftPane
            secondComponent = detailContainer
            setHonorComponentsMinimumSize(true)
        }

        val root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            add(splitter, BorderLayout.CENTER)
        }
        rootPanel = root
        reset()
        return root
    }

    override fun isModified(): Boolean {
        val state = settings.state
        val builtinIds = ProviderRegistry.builtinSpecs().map { it.id }.toSet()

        for (draft in drafts.filter { !it.isCustom }) {
            val saved = state.providers[draft.id] ?: OpenAirSettings.ProviderOverrideState()
            if (draft.customExecutable.trim() != saved.customExecutable.trim()) return true
            if (draft.extraArgs.trim() != saved.extraArgs.trim()) return true
            if (draft.envText.trim() != saved.envText.trim()) return true
            if (draft.hidden != saved.hidden) return true
            if (nonEmptyMap(draft.defaultOptions) != nonEmptyMap(saved.defaultOptions)) return true
        }

        val savedCustoms = state.customProviders.filter { it.id.isNotBlank() && it.id !in builtinIds }
        val draftCustoms = drafts.filter { it.isCustom }
        if (savedCustoms.size != draftCustoms.size) return true
        for (i in draftCustoms.indices) {
            val d = draftCustoms[i]
            val s = savedCustoms[i]
            if (d.id != s.id.trim()) return true
            if (d.name.trim() != s.name.trim()) return true
            if (d.customExecutable.trim() != s.command.trim()) return true
            if (d.extraArgs.trim() != s.args.trim()) return true
            if (d.envText.trim() != s.envText.trim()) return true
            if (d.hidden != s.hidden) return true
            if (nonEmptyMap(d.defaultOptions) != nonEmptyMap(s.defaultOptions)) return true
        }
        return false
    }

    override fun apply() {
        val state = settings.state
        for (draft in drafts.filter { !it.isCustom }) {
            val ov = state.providers.getOrPut(draft.id) { OpenAirSettings.ProviderOverrideState() }
            ov.customExecutable = draft.customExecutable.trim()
            ov.extraArgs = draft.extraArgs.trim()
            ov.envText = draft.envText.trim()
            ov.hidden = draft.hidden
            ov.defaultOptions = LinkedHashMap(nonEmptyMap(draft.defaultOptions))
        }

        state.customProviders = drafts.filter { it.isCustom }.map { d ->
            OpenAirSettings.CustomProviderState(
                id = d.id.trim(),
                name = d.name.trim().ifEmpty { d.id.trim() },
                command = d.customExecutable.trim(),
                args = d.extraArgs.trim(),
                envText = d.envText.trim(),
                loginHint = "",
                hidden = d.hidden,
                defaultOptions = LinkedHashMap(nonEmptyMap(d.defaultOptions)),
            )
        }.toMutableList()

        SettingsUiKit.notifySettingsApplied(refreshProviders = true)
        probeAllAgents(refreshShellEnv = false)
    }

    override fun reset() {
        val prevId = selectedDraft()?.id ?: lastSelectedId
        drafts.clear()
        val state = settings.state
        val resolvedBuiltins = ProviderRegistry.listSpecs()
            .filter { it.source == "builtin" }
            .associateBy { it.id }

        for (base in ProviderRegistry.builtinSpecs()) {
            val ov = state.providers[base.id] ?: OpenAirSettings.ProviderOverrideState()
            val resolved = resolvedBuiltins[base.id]
            drafts.add(
                AgentDraft(
                    id = base.id,
                    isCustom = false,
                    baseCommand = base.command,
                    baseArgs = base.args,
                    commandAliases = base.commandAliases,
                    installHint = base.installHint,
                    description = base.description,
                    hasFileOverride = resolved?.hasFileOverride == true,
                    name = base.name,
                    customExecutable = ov.customExecutable,
                    extraArgs = ov.extraArgs,
                    envText = ov.envText,
                    hidden = ov.hidden,
                    defaultOptions = LinkedHashMap(ov.defaultOptions),
                ),
            )
        }

        val builtinIds = ProviderRegistry.builtinSpecs().map { it.id }.toSet()
        for (cp in state.customProviders) {
            if (cp.id.isBlank() || cp.id in builtinIds) continue
            drafts.add(
                AgentDraft(
                    id = cp.id.trim(),
                    isCustom = true,
                    baseCommand = cp.command.trim(),
                    baseArgs = emptyList(),
                    commandAliases = emptyList(),
                    installHint = "自定义 ACP Agent。",
                    description = "",
                    hasFileOverride = false,
                    name = cp.name.trim().ifEmpty { cp.id.trim() },
                    customExecutable = cp.command.trim(),
                    extraArgs = cp.args,
                    envText = cp.envText,
                    hidden = cp.hidden,
                    defaultOptions = LinkedHashMap(cp.defaultOptions),
                ),
            )
        }

        refilterList(keepSelectionId = prevId ?: drafts.firstOrNull()?.id)
        probeAllAgents(refreshShellEnv = false)
    }

    override fun disposeUIResources() {
        disposed.set(true)
        probeGeneration.incrementAndGet()
        installing.values.forEach { it.cancelled.set(true) }
    }

    private fun nonEmptyMap(map: Map<String, String>): Map<String, String> =
        map.filter { it.value.isNotBlank() }

    private fun selectedDraft(): AgentDraft? =
        (agentList.selectedValue as? ListRow.Item)?.draft

    private fun isInstalledRow(draft: AgentDraft): Boolean {
        val probe = probeStates[draft.id]
        return probe is ProbeState.Found || draft.isCustom || draft.customExecutable.trim().isNotEmpty()
    }

    private fun setupAgentList() {
        agentList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        agentList.emptyText.text = "未找到匹配的 Agent"
        agentList.cellRenderer = object : ListCellRenderer<ListRow> {
            override fun getListCellRendererComponent(
                list: JList<out ListRow>,
                value: ListRow,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean,
            ): Component {
                if (value is ListRow.Section) {
                    return JBPanel<JBPanel<*>>(BorderLayout()).apply {
                        isOpaque = false
                        border = JBUI.Borders.empty(if (index == 0) 4 else 10, 8, 3, 8)
                        add(
                            JBLabel(value.header).apply {
                                foreground = UIUtil.getContextHelpForeground()
                                font = JBUI.Fonts.smallFont()
                            },
                            BorderLayout.WEST,
                        )
                    }
                }

                val item = (value as ListRow.Item).draft
                val installed = isInstalledRow(item)
                val probe = probeStates[item.id]

                val panel = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
                    isOpaque = true
                    background = if (isSelected) list.selectionBackground else list.background
                    border = JBUI.Borders.empty(5, 8)
                }
                val fg = when {
                    isSelected -> list.selectionForeground
                    !installed -> UIUtil.getContextHelpForeground()
                    else -> list.foreground
                }

                val nameLabel = JBLabel(item.name.ifBlank { item.id }, SettingsUiKit.agentVendorIcon(item.id, 16), JBLabel.LEFT).apply {
                    iconTextGap = JBUI.scale(8)
                    foreground = fg
                }

                val trailingText = when {
                    installing.containsKey(item.id) -> "安装中"
                    item.hidden -> "已隐藏"
                    probe is ProbeState.Checking -> "检测中"
                    probe is ProbeState.NotFound && !installed -> "未找到"
                    item.isCustom -> "自定义"
                    else -> ""
                }
                panel.add(nameLabel, BorderLayout.CENTER)
                if (trailingText.isNotEmpty()) {
                    panel.add(
                        JBLabel(trailingText).apply {
                            foreground = if (isSelected) list.selectionForeground else UIUtil.getContextHelpForeground()
                            font = JBUI.Fonts.smallFont()
                        },
                        BorderLayout.EAST,
                    )
                }
                return panel
            }
        }

        // Skip section headers when navigating with keyboard arrows or clicking.
        agentList.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val idx = agentList.selectedIndex
                if (e.keyCode == KeyEvent.VK_DOWN && idx + 1 < listModel.size() && listModel.getElementAt(idx + 1) is ListRow.Section) {
                    if (idx + 2 < listModel.size()) {
                        agentList.selectedIndex = idx + 2
                        e.consume()
                    }
                } else if (e.keyCode == KeyEvent.VK_UP && idx - 1 >= 0 && listModel.getElementAt(idx - 1) is ListRow.Section) {
                    if (idx - 2 >= 0) {
                        agentList.selectedIndex = idx - 2
                        e.consume()
                    } else {
                        e.consume()
                    }
                }
            }
        })

        agentList.addListSelectionListener { e ->
            if (e.valueIsAdjusting) return@addListSelectionListener
            val value = agentList.selectedValue
            if (value is ListRow.Section) {
                val idx = agentList.selectedIndex
                val nextItem = ((idx + 1) until listModel.size()).firstOrNull { listModel.getElementAt(it) is ListRow.Item }
                    ?: ((idx - 1) downTo 0).firstOrNull { listModel.getElementAt(it) is ListRow.Item }
                if (nextItem != null) {
                    agentList.selectedIndex = nextItem
                }
                return@addListSelectionListener
            }
            lastSelectedId = (value as? ListRow.Item)?.draft?.id
            renderSelectedDetail()
        }
    }

    private fun refilterList(keepSelectionId: String?) {
        val query = searchField.text.trim().lowercase()
        val prev = keepSelectionId ?: selectedDraft()?.id ?: lastSelectedId
        listModel.clear()

        val filtered = drafts.filter { d ->
            if (query.isEmpty()) true
            else {
                d.name.lowercase().contains(query) ||
                    d.id.lowercase().contains(query) ||
                    d.baseCommand.lowercase().contains(query) ||
                    d.customExecutable.lowercase().contains(query)
            }
        }

        val installed = filtered.filter { isInstalledRow(it) }
        val notInstalled = filtered.filter { !isInstalledRow(it) }

        if (installed.isNotEmpty()) {
            listModel.addElement(ListRow.Section("已安装"))
            installed.forEach { listModel.addElement(ListRow.Item(it)) }
        }
        if (notInstalled.isNotEmpty()) {
            listModel.addElement(ListRow.Section("未安装"))
            notInstalled.forEach { listModel.addElement(ListRow.Item(it)) }
        }

        var targetIdx = -1
        for (i in 0 until listModel.size()) {
            val row = listModel.getElementAt(i)
            if (row is ListRow.Item && row.draft.id == prev) {
                targetIdx = i
                break
            }
        }
        if (targetIdx < 0) {
            targetIdx = (0 until listModel.size()).firstOrNull { listModel.getElementAt(it) is ListRow.Item } ?: -1
        }
        if (targetIdx >= 0) {
            agentList.selectedIndex = targetIdx
            lastSelectedId = (listModel.getElementAt(targetIdx) as ListRow.Item).draft.id
        }
        renderSelectedDetail()
    }

    private fun probeAllAgents(refreshShellEnv: Boolean) {
        val gen = probeGeneration.incrementAndGet()
        val specs = drafts.map { it.toSpec() }
        specs.forEach { probeStates[it.id] = ProbeState.Checking }
        agentList.repaint()
        renderSelectedDetail()

        AppExecutorUtil.getAppExecutorService().execute {
            if (refreshShellEnv) {
                ShellEnvResolver.refresh()
            }
            val results = LinkedHashMap<String, ProbeState>()
            for (spec in specs) {
                if (disposed.get() || probeGeneration.get() != gen) return@execute
                val found = ProviderRegistry.findInstalledExecutable(spec)
                results[spec.id] = if (found != null) ProbeState.Found(found) else ProbeState.NotFound
            }
            SwingUtilities.invokeLater {
                if (disposed.get() || probeGeneration.get() != gen) return@invokeLater
                probeStates.putAll(results)
                refilterList(keepSelectionId = selectedDraft()?.id ?: lastSelectedId)
            }
        }
    }

    private fun checkAcpVersion(draft: AgentDraft) {
        val gen = probeGeneration.get()
        val spec = draft.toSpec()
        probeStates[draft.id] = ProbeState.Checking
        agentList.repaint()
        renderSelectedDetail()

        AppExecutorUtil.getAppExecutorService().execute {
            ShellEnvResolver.refresh()
            val found = ProviderRegistry.findInstalledExecutable(spec)
            val nextState = if (found != null) ProbeState.Found(found) else ProbeState.NotFound
            SwingUtilities.invokeLater {
                if (disposed.get() || probeGeneration.get() != gen) return@invokeLater
                probeStates[draft.id] = nextState
                refilterList(keepSelectionId = draft.id)
                if (found != null) {
                    val project = SettingsUiKit.currentProject(rootPanel)
                    if (project != null && !project.isDisposed) {
                        val discovery = project.service<ModelDiscoveryService>()
                        discovery.discoverAsync(draft.id, force = true) {
                            SwingUtilities.invokeLater {
                                if (!disposed.get() && selectedDraft()?.id == draft.id) {
                                    renderSelectedDetail()
                                }
                            }
                        }
                        renderSelectedDetail()
                    }
                }
            }
        }
    }

    private fun renderSelectedDetail() {
        detailContainer.removeAll()
        val draft = selectedDraft()
        if (draft == null) {
            detailContainer.add(emptyDetailLabel, BorderLayout.CENTER)
            detailContainer.revalidate()
            detailContainer.repaint()
            return
        }

        loadingFields = true
        try {
            val probe = probeStates[draft.id]
            val resolvedPath = (probe as? ProbeState.Found)?.path
            val isFound = probe is ProbeState.Found

            // Header: 32px icon + title + colored dot status + right `安装` (for uninstalled) / `删除` (for custom)
            val iconLabel = JBLabel(SettingsUiKit.agentVendorIcon(draft.id, 30))
            val titleLabel = JBLabel(draft.name.ifBlank { draft.id }).apply {
                font = JBUI.Fonts.label(15f).asBold()
            }
            val managedFound = resolvedPath != null && AgentInstaller.isManagedPath(resolvedPath)
            val (dotColor, statusText) = when {
                probe is ProbeState.Found && managedFound -> SettingsUiKit.OK_FG to "已安装"
                probe is ProbeState.Found -> SettingsUiKit.OK_FG to "已在 PATH 中找到"
                probe is ProbeState.NotFound -> UIUtil.getContextHelpForeground() to "未在 PATH 中找到"
                else -> UIUtil.getContextHelpForeground() to "正在检测 PATH…"
            }
            val statusRow = JBLabel(statusText, SettingsUiKit.statusDotIcon(dotColor, 7), JBLabel.LEFT).apply {
                iconTextGap = JBUI.scale(6)
                foreground = UIUtil.getContextHelpForeground()
                font = JBUI.Fonts.smallFont()
            }
            val titleBlock = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(2))).apply {
                isOpaque = false
                add(titleLabel, BorderLayout.NORTH)
                add(statusRow, BorderLayout.SOUTH)
            }
            val headerLeft = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(10), 0)).apply {
                isOpaque = false
                add(iconLabel, BorderLayout.WEST)
                add(titleBlock, BorderLayout.CENTER)
            }

            val activeInstall = installing[draft.id]
            val installError = installErrors[draft.id]

            val headerRight = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                if (draft.isCustom) {
                    add(
                        JButton("删除").apply {
                            addActionListener { deleteCustomAgent(draft) }
                        },
                    )
                } else if (!isFound && AgentInstaller.canInstall(draft.id)) {
                    if (activeInstall != null) {
                        add(JButton("安装中…").apply { isEnabled = false })
                        add(
                            JButton("取消").apply {
                                addActionListener {
                                    activeInstall.cancelled.set(true)
                                }
                            },
                        )
                    } else {
                        add(
                            JButton("安装").apply {
                                putClientProperty("JButton.buttonType", "default")
                                addActionListener { startInstall(draft) }
                            },
                        )
                    }
                }
            }
            val header = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(8), 0)).apply {
                border = JBUI.Borders.empty(0, 0, 10, 0)
                add(headerLeft, BorderLayout.WEST)
                add(headerRight, BorderLayout.EAST)
            }

            val formBuilder = FormBuilder.createFormBuilder()
                .addComponent(header)

            if (activeInstall != null) {
                val bar = JProgressBar().apply { isIndeterminate = true }
                val progressPanel = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(4))).apply {
                    isOpaque = false
                    add(bar, BorderLayout.NORTH)
                    add(SettingsUiKit.hintLabel(activeInstall.message), BorderLayout.CENTER)
                }
                formBuilder
                    .addComponent(progressPanel)
                    .addVerticalGap(JBUI.scale(8))
            } else if (!installError.isNullOrBlank()) {
                formBuilder
                    .addComponent(SettingsUiKit.errorBanner(installError))
                    .addVerticalGap(JBUI.scale(8))
            }

            if (!isFound && draft.description.isNotBlank()) {
                formBuilder
                    .addComponent(
                        JBLabel(draft.description).apply {
                            foreground = UIUtil.getContextHelpForeground()
                        },
                    )
                    .addVerticalGap(JBUI.scale(8))
            }

            // ACP 版本 section (replaces OpenIDEA's CLI 版本; 登录 section is intentionally omitted)
            val discoveryService = SettingsUiKit.currentProject(rootPanel)?.service<ModelDiscoveryService>()
            val cachedDiscovery = discoveryService?.cachedDiscovery(draft.id)
            val discovering = discoveryService?.isDiscovering(draft.id) == true
            val discoveryError = discoveryService?.discoveryError(draft.id)

            val acpVersionText = when {
                discovering -> "正在探测 ACP 版本…"
                cachedDiscovery != null -> {
                    val parts = buildList {
                        cachedDiscovery.protocol?.takeIf { it.isNotBlank() }?.let { add(it) }
                        cachedDiscovery.agentVersion?.takeIf { it.isNotBlank() }?.let { add("Agent v$it") }
                    }
                    if (parts.isEmpty()) "已连接（未上报版本）" else parts.joinToString(" · ")
                }
                discoveryError != null -> "探测失败：$discoveryError"
                else -> "未检测"
            }

            val checkAcpBtn = JButton("检测 ACP 版本").apply {
                isEnabled = !discovering
                addActionListener { checkAcpVersion(draft) }
            }
            val acpVersionRow = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(checkAcpBtn)
                add(
                    JBLabel(acpVersionText).apply {
                        foreground = if (discoveryError != null && !discovering) {
                            SettingsUiKit.WARN_FG
                        } else {
                            UIUtil.getContextHelpForeground()
                        }
                    },
                )
            }

            formBuilder
                .addComponent(SettingsUiKit.sectionSeparator("ACP 版本"))
                .addComponent(acpVersionRow)
                .addVerticalGap(JBUI.scale(10))

            // 新任务 section
            val showInPickerCheck = JBCheckBox("在智能体选择器中显示", !draft.hidden).apply {
                addActionListener {
                    if (!loadingFields) {
                        draft.hidden = !isSelected
                        agentList.repaint()
                    }
                }
            }
            formBuilder
                .addComponent(SettingsUiKit.sectionSeparator("新任务"))
                .addComponent(showInPickerCheck)

            val discoveredOptions = cachedDiscovery?.config.orEmpty().filter { it.values.isNotEmpty() }
            if (discoveredOptions.isNotEmpty()) {
                for (opt in discoveredOptions) {
                    val currentLabel = opt.values.firstOrNull { it.value == opt.current }?.name
                        ?: opt.current
                        ?: opt.defaultValue
                    val defaultText = if (!currentLabel.isNullOrBlank()) {
                        "智能体默认 ($currentLabel)"
                    } else {
                        "智能体默认"
                    }
                    val items = buildList {
                        add(OptionChoiceItem("", defaultText))
                        opt.values.forEach { v -> add(OptionChoiceItem(v.value, v.name)) }
                    }
                    val savedVal = draft.defaultOptions[opt.id].orEmpty()
                    val combo = ComboBox(items.toTypedArray()).apply {
                        selectedIndex = items.indexOfFirst { it.value == savedVal }.coerceAtLeast(0)
                        addActionListener {
                            if (!loadingFields) {
                                val chosen = (selectedItem as? OptionChoiceItem)?.value.orEmpty()
                                if (chosen.isBlank()) {
                                    draft.defaultOptions.remove(opt.id)
                                } else {
                                    draft.defaultOptions[opt.id] = chosen
                                }
                            }
                        }
                    }
                    formBuilder.addLabeledComponent("${opt.name}:", combo)
                }
                formBuilder.addComponentToRightColumn(
                    SettingsUiKit.hintLabel("以\"新任务\"页上的选择为准；在那之前，以及切换智能体之后，使用这里的设置。"),
                )
            } else {
                formBuilder
                    .addVerticalGap(JBUI.scale(2))
                    .addComponent(
                        SettingsUiKit.hintLabel("智能体运行过一次会话后，才能在这里选择它的模型和模式。"),
                    )
            }

            // 启动 section
            formBuilder
                .addVerticalGap(JBUI.scale(10))
                .addComponent(SettingsUiKit.sectionSeparator("启动"))

            if (draft.isCustom) {
                val nameField = JBTextField(draft.name).apply {
                    document.addDocumentListener(object : DocumentAdapter() {
                        override fun textChanged(e: DocumentEvent) {
                            if (!loadingFields) {
                                draft.name = text
                                titleLabel.text = text.ifBlank { draft.id }
                                agentList.repaint()
                            }
                        }
                    })
                }
                formBuilder.addLabeledComponent("显示名称:", nameField)
            }

            val cmdPreviewField = JBTextField(draft.effectiveCommand(null))
            val updatePreview = {
                cmdPreviewField.text = draft.effectiveCommand(null)
            }

            val exeField = JBTextField(draft.customExecutable).apply {
                emptyText.text = if (draft.isCustom) {
                    "可执行文件名或绝对路径"
                } else {
                    "自动检测 (${draft.baseCommand})"
                }
                document.addDocumentListener(object : DocumentAdapter() {
                    override fun textChanged(e: DocumentEvent) {
                        if (!loadingFields) {
                            draft.customExecutable = text
                            updatePreview()
                            agentList.repaint()
                        }
                    }
                })
            }
            val browseBtn = JButton(AllIcons.Nodes.Folder).apply {
                toolTipText = "浏览可执行文件"
                addActionListener {
                    val descriptor = FileChooserDescriptor(true, false, false, false, false, false).apply {
                        title = "选择 Agent 可执行文件"
                    }
                    val chosen = FileChooser.chooseFile(
                        descriptor,
                        SettingsUiKit.currentProject(rootPanel),
                        null,
                    )
                    if (chosen != null) {
                        exeField.text = chosen.path
                    }
                }
            }
            val exeActions = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
                isOpaque = false
                add(browseBtn)
                if (!draft.isCustom && draft.customExecutable.isNotBlank()) {
                    add(
                        JButton("重置").apply {
                            toolTipText = "清除自定义可执行文件覆盖"
                            addActionListener { exeField.text = "" }
                        },
                    )
                }
            }
            val exeRow = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(4), 0)).apply {
                add(exeField, BorderLayout.CENTER)
                add(exeActions, BorderLayout.EAST)
            }
            val exeHint = if (resolvedPath != null) {
                "留空则使用 $resolvedPath。对新会话生效。"
            } else {
                "留空则在 PATH 中查找。对新会话生效。"
            }

            val extraArgsField = JBTextField(draft.extraArgs).apply {
                document.addDocumentListener(object : DocumentAdapter() {
                    override fun textChanged(e: DocumentEvent) {
                        if (!loadingFields) {
                            draft.extraArgs = text
                            updatePreview()
                            agentList.repaint()
                        }
                    }
                })
            }

            val envField = JBTextField(draft.envText).apply {
                font = SettingsUiKit.monoFont()
                emptyText.text = "NAME=value; OTHER=value"
                document.addDocumentListener(object : DocumentAdapter() {
                    override fun textChanged(e: DocumentEvent) {
                        if (!loadingFields) {
                            draft.envText = text
                        }
                    }
                })
            }

            formBuilder
                .addLabeledComponent(
                    "命令:",
                    SettingsUiKit.monospaceCopyRow(cmdPreviewField, "复制命令"),
                )
                .addLabeledComponent("可执行文件:", exeRow)
                .addComponentToRightColumn(SettingsUiKit.hintLabel(exeHint))
                .addLabeledComponent("附加实参:", extraArgsField)
                .addComponentToRightColumn(SettingsUiKit.hintLabel("附加到启动命令末尾；含空格的参数请加引号。"))
                .addLabeledComponent("环境变量:", envField)
                .addComponentToRightColumn(SettingsUiKit.hintLabel("覆盖智能体进程的环境变量。对新会话生效。"))

            if (draft.hasFileOverride) {
                val configPath = runCatching { ProviderRegistry.configFile().toString() }.getOrDefault("providers.json")
                formBuilder
                    .addVerticalGap(JBUI.scale(10))
                    .addComponent(
                        SettingsUiKit.infoBanner(
                            "检测到 <code>$configPath</code> 中也有覆盖配置；UI 中的设置优先级更高。",
                            actionText = "复制路径",
                            onAction = { SettingsUiKit.copyToClipboard(configPath) },
                        ),
                    )
            }

            formBuilder.addComponentFillVertically(JBPanel<JBPanel<*>>(), 0)

            val form = formBuilder.panel.apply {
                border = JBUI.Borders.empty(12, 16, 14, 16)
            }
            detailContainer.add(
                JBScrollPane(form).apply {
                    border = JBUI.Borders.empty()
                },
                BorderLayout.CENTER,
            )
        } finally {
            loadingFields = false
        }
        detailContainer.revalidate()
        detailContainer.repaint()
    }

    private fun startInstall(draft: AgentDraft) {
        if (installing.containsKey(draft.id)) return
        val progress = InstallProgress(message = "正在准备安装 ${draft.name}…")
        installing[draft.id] = progress
        installErrors.remove(draft.id)
        agentList.repaint()
        renderSelectedDetail()

        AppExecutorUtil.getAppExecutorService().execute {
            try {
                AgentInstaller.install(
                    agentId = draft.id,
                    onProgress = { msg ->
                        progress.message = msg
                        SwingUtilities.invokeLater {
                            if (!disposed.get() && selectedDraft()?.id == draft.id) {
                                renderSelectedDetail()
                            }
                        }
                    },
                    isCancelled = { progress.cancelled.get() },
                )
                SwingUtilities.invokeLater {
                    installing.remove(draft.id)
                    installErrors.remove(draft.id)
                    if (!disposed.get()) {
                        SettingsUiKit.notifySettingsApplied(refreshProviders = true)
                        probeAllAgents(refreshShellEnv = true)
                    }
                }
            } catch (_: InterruptedException) {
                SwingUtilities.invokeLater {
                    installing.remove(draft.id)
                    if (!disposed.get()) {
                        agentList.repaint()
                        if (selectedDraft()?.id == draft.id) {
                            renderSelectedDetail()
                        }
                    }
                }
            } catch (e: Exception) {
                val errMsg = e.message?.trim().takeIf { !it.isNullOrEmpty() } ?: "安装失败"
                SwingUtilities.invokeLater {
                    installing.remove(draft.id)
                    installErrors[draft.id] = errMsg
                    if (!disposed.get()) {
                        agentList.repaint()
                        if (selectedDraft()?.id == draft.id) {
                            renderSelectedDetail()
                        }
                    }
                }
            }
        }
    }

    private fun deleteCustomAgent(draft: AgentDraft) {
        val choice = Messages.showYesNoDialog(
            rootPanel ?: detailContainer,
            "确定删除自定义 Agent '${draft.name}' 吗？",
            "删除自定义 Agent",
            Messages.getQuestionIcon(),
        )
        if (choice != Messages.YES) return
        drafts.removeAll { it.id == draft.id }
        probeStates.remove(draft.id)
        refilterList(keepSelectionId = drafts.firstOrNull()?.id)
    }
}
