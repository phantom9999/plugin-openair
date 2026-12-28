# OpenAir（CLion 插件）需求分析、OpenIDEA 架构剖析与实施路线图

> **定位**：将 OpenIDEA「智能体（Agents）」的核心聊天与多会话体验移植到 JetBrains CLion，替代仅支持 TUI 的原生 Air 插件。  
> **三大目标 Harness**：Claude Code、Codex、AGY（Google Antigravity），统一基于 **ACP（Agent Client Protocol）** 协议驱动。  
> **状态**：M0 / M1 / M2 / M3 代码已完成，待本机编译与 CLion 实测验证。

---

## 1. 背景与需求分析

### 1.1 现状痛点
- CLion 现有 Air 插件仅提供终端 TUI 交互，缺乏现代化的结构化 Chat UI。
- 阅读长回复、展开/折叠思考过程、查看工具调用输出与文件 Diff、在多个并行任务之间切换的效率较低。
- 与 CLion 编辑区、项目树、原生 Diff 查看器、文件跳转之间的联动体验不够流畅。

### 1.2 核心需求与产品形态
目标是将 OpenIDEA「智能体」最具价值的核心体验完整移植到 CLion（基于 IntelliJ Platform，同时自然兼容 IDEA、PyCharm 等同源 IDE）：

1. **侧栏（Sidebar ToolWindow）—— Session 管理中心**
   - 展示当前项目的全部 Session（任务）列表。
   - 按需要用户处理的程度自动分组：**等待输入（Needs Input）** / **运行中（Running）** / **待审阅（Ready）** / **失败（Failed）** / **用量受限（Limited）** / **已归档（Archived）**，并支持置顶分组。
   - 支持实时搜索、未读状态/角标提示、新建任务按钮、右键菜单（打开、重命名、置顶、归档/取消归档、删除）。
2. **编辑区（Editor Area Tab）—— 与代码文件同位置的 Chat UI**
   - 在主编辑区以标签页（Tab）形态打开**「新建任务页」**与**「Session Chat UI」**。
   - 支持多个 Session 并行打开、分屏对照代码阅读与修改、关闭后随时从侧栏重新唤醒。
   - 侧栏点击已打开的 Session 直接激活对应 Tab，避免重复打开。
3. **三大 Harness 统一接入**
   - 支持 **Claude Code**、**Codex**、**AGY（Google Antigravity）**。
   - 统一使用 **ACP（stdio NDJSON JSON-RPC 2.0）** 通信，不引入三套独立的私有协议实现。
4. **核心对话与 IDE 协同体验**
   - 流式 Markdown 回复、代码高亮与复制、可折叠思考过程（流式展开、完成后折叠并显示耗时）。
   - 结构化工具调用卡片（按 `read` / `edit` / `execute` / `search` / `fetch` 分类、ANSI 输出、内联 Diff 预览、点击文件路径跳转到 CLion 编辑器）。
   - Plan 进度列表、内联权限审批卡片（Allow Once / Always / Reject 等）、运行中消息排队（Queue）与停止（Stop）。
   - `@` 文件引用补全、`/` 斜杠命令补全、图片粘贴/附件、编辑器右键「Send to Agent」、CLion 原生 Diff 审查改动。

### 1.3 非目标（首期不做）
为保持范围聚焦、尽快产出日常可用版本，以下 OpenIDEA 高级能力**不纳入首期**：
- 多机远程 SSH Agent 调度。
- Swarm 多智能体团队编排与蜂巢关系图。
- 定时自动化（Automations / `/loop`）。
- 手机端同步与移动端界面。
- ACP Registry 全量第三方商店浏览与安装。
- 模型服务商网关配置界面（Model Services / New API 预设）。

---

## 2. OpenIDEA「智能体」功能与实现深度剖析

OpenIDEA 将「智能体」拆分为 Rust 后端引擎（`crates/ide-agent/`）与 React/TypeScript 前端模块（`src/features/agents/`）两层，通过类型化 IPC 命令与事件流解耦。

```mermaid
flowchart LR
  subgraph UI["OpenIDEA Frontend (src/features/agents/)"]
    TW["AgentsView (ToolWindow)"]
    Home["HomeEditor (New Task Tab)"]
    Sess["SessionEditor (Chat Tab)"]
    Stream["Stream / toolEntries / messages"]
    Comp["SessionComposer / Header"]
    Sess --> Stream
    Sess --> Comp
  end

  subgraph IPC["IPC & Event Stream"]
    Cmd["Commands (create / send / cancel / config)"]
    Evt["AgentEvent Sink (40ms batch flush)"]
  end

  subgraph Backend["OpenIDEA Backend (crates/ide-agent/)"]
    Mgr["AgentManager (lib.rs)"]
    Prov["ProviderSpec (provider.rs)"]
    Acp["ACP Dialect & Normalizer (acp/)"]
    Disc["Model Discovery (acp/discover.rs)"]
    TL["Timeline & Conversation"]
    Aux["Worktree / Elicitation / MCP / External"]
    Mgr --> Prov
    Mgr --> Acp
    Mgr --> Disc
    Mgr --> TL
    Mgr --> Aux
  end

  subgraph Agents["Agent Child Processes (stdio NDJSON)"]
    C["claude / claude-agent-acp"]
    X["codex app-server / codex-acp"]
    A["agy acp"]
  end

  UI --> Cmd --> Mgr
  Mgr --> Evt --> UI
  Acp --> C
  Acp --> X
  Acp --> A
```

### 2.1 后端实现剖析（`crates/ide-agent/`）

| 模块 | 核心职责与关键实现细节 |
| --- | --- |
| `lib.rs`（`AgentManager`） | 管理单个项目的全部任务（`Task`）生命周期；通过 `FLUSH_DELAY = 40ms` 批量向前端推送时间线变更，通过 `SAVE_DELAY = 250ms` 防抖落盘；支持 `IDLE_RELEASE = 5min` 自动停止空闲但可恢复（`session/load` / `session/resume`）的 Agent 进程，下次发消息时无感重载；通过 `AgentSink` 推送事件。 |
| `provider.rs` | 维护内置 `BUILTIN` Agent 列表、可执行文件与启动参数、`login_hint` 与 `LoginLaunch` 登录命令推导、Node 运行时准备（`prepare_node`），以及用户 `<config>/agents/<id>.toml` 自定义覆盖机制。 |
| `acp/mod.rs`（协议协商层） | **ACP v1 / v2 双代协议透明协商**：构造同时携带 v1 与 v2 字段的 `initialize` 请求（`initialize_params`），根据响应中是否存在 `info` 字段判定协议代际（`Negotiated.generation`），并对上层统一呈现 v1 语义。核心转换包括：`session/prompt` 在 v2 下收到即返回，回合结束由 `state_update (state: "idle")` 判定；`session/load` → `session/resume`；`authenticate` → `auth/login`；`session/set_config_option` 自动补齐 `type: "id" \| "boolean"`。 |
| `acp/normalize.rs`（消息归一化） | 将 ACP v2 的增量协议结构归一化为 v1 `session/update`：处理 `tool_call_update` 首帧补全为 `tool_call`、`tool_call_content_chunk` 追加内容、`terminal_update` / `terminal_output_chunk`（Base64 解码、尾部截断 64KB）、`plan_update` / `plan_removed`、`compaction_update` / `compaction_summary_chunk`，以及 `agent_message` / `agent_thought` 与对应 chunk 去重合并。 |
| `acp/discover.rs`（能力探测） | 免发 Prompt 探测模型、思考强度、模式与斜杠命令：启动临时子进程执行 `session/new`（带 `ephemeral` 标记且 `mcpServers: []` 避免拉起项目 MCP），读取 `configOptions` 与各模型专属 `thought_level`（支持按需 `set_config_option` 探测并恢复原模型），若支持 `session/close` 则关闭释放，结果本地缓存（15 分钟 TTL）。 |
| `model.rs` | 定义核心 IPC 类型：`AgentStatus`（`Starting` / `Running` / `NeedsInput` / `Ready` / `Failed` / `Limited` / `Archived`）、`AgentEntry`（`User` / `Agent` / `Thought` / `Tool` / `Plan` / `Subagent` / `Message` / `Permission` / `Question` / `Notice` / `Error`）、`AgentConfigOption`、`AgentCommand`、`AgentUsage`、`AgentCapabilities` 等。 |
| `timeline.rs` & `conversation.rs` | 将流式 `session/update` 折叠为结构化 `Timeline`（`entries: Vec<AgentEntry>`）；单工具文本输出按尾部保留 `MAX_OUTPUT = 64KB`；`Conversation` 同时维护主时间线与按 `sessionId` 索引的 Subagent 子时间线；支持 `seal()` 隔离启动提示与正式回复，以及基于历史比对的回放去重。 |
| 辅助子系统 | `worktree.rs`（Git worktree 隔离与按轮次文件变更对比）、`elicitation.rs`（ACP `elicitation/create` 表单/URL 及 `AskUserQuestion` 适配）、`mcp.rs`（向 `session/new` 透传 `mcpServers`）、`external.rs`（`session/list` 导入外部终端会话）、`tool_diff.rs`（解析工具 diff 与 Windows 路径规范化）。 |

### 2.2 前端实现剖析（`src/features/agents/`）

| 模块 | 核心职责与关键 UX 设计 |
| --- | --- |
| `index.ts` | 注册右侧 `Agents` ToolWindow（带未读/待输入角标）、多种编辑区扩展类型（`HOME_KIND`、`SESSION_KIND`、`CHANGES_KIND` 等）、编辑器/项目树右键「发送给 Agent」、选区浮现按钮及快捷键注册。 |
| `AgentsView.tsx` | 桌面端任务树：Pinned 置顶区、自定义分组、状态分组（Waiting / Failed / Limited / Running / Ready / Archived）、多项目分组开关、实时搜索框、任务状态图标（Spinner / Warning / Close / Pause / Clock）与右键菜单。 |
| `HomeEditor.tsx` | 新建任务页：居中大型 Prompt 输入框、Agent / 模型 / 思考强度 / 模式选择器、Local 与 Git Worktree 切换（含分支与可复用 worktree 选择）、Agent 版本探测（`initialize` probe）、`/` 命令与 `@` 文件引用。 |
| `SessionEditor.tsx` | 对话标签页容器：协调 `SessionHeader`、`SessionStream`、`QuestionCard`、`SessionComposer`；隐藏标签页时通过 `useAgentsWhileShown` 暂停订阅重渲染，切换回来一次性追平；管理 Subagent 下钻路径与焦点转发。 |
| `session/SessionHeader.tsx` | 紧凑顶部栏：Agent 图标与名称、项目/分支/Worktree 标签（点击复制路径）、压缩次数与限额提示、「显示更改」与终端快捷入口。 |
| `session/Stream.tsx` | 对话流引擎：通过 `useOffscreenRows` + `IntersectionObserver` 记录行高并跳过离屏渲染，防止长对话卡顿与滚动跳变；`createStreamFollow` 实现智能贴底跟随（用户向上滚动后停止强制拉底）；支持 `Cmd+F` 查找与回合导航条（`TurnRail`）。 |
| `session/toolEntries.tsx` & `session/messages.tsx` | 消息与工具渲染：`ThoughtEntry`（auto 模式下流式展开、完成后自动折叠并显示耗时）；`ToolEntry`（按 `read/edit/delete/move/search/execute/fetch/think` 映射图标、ANSI 终端输出渲染、`InlineDiffOutput` 内联 Diff、标题中文件路径可点击打开）；`PlanEntry`、`SubagentCard`、`UserMessage`（编辑/回滚/引用）、`AgentMessage`（复制/引用/重新生成/分支对话）。 |
| `session/SessionComposer.tsx` | 输入区：模型/模式/思考强度快捷切换、上下文用量圆环（`ContextMeter`）、运行中消息排队（Queue，支持编辑/删除/立即发送）、Stop 按钮（含 pending/timedOut/landed 状态防误触）、权限请求行与后台任务输出查看。 |

---

## 3. 三大 Harness 的纯 ACP 接入分析

### 3.1 结论：是否只需要 ACP？
**是的。** Claude Code、Codex、AGY（Google Antigravity）均可通过 **ACP（stdio 上的 NDJSON JSON-RPC 2.0）** 统一驱动。对 `plugin-openair` 而言，纯 ACP 架构具有显著优势：
- 单一协议适配器与归一化层即可覆盖全部三端，大幅降低维护成本。
- 无需逆向或耦合三个 CLI 各自快速演变的私有流式格式。
- 上层 `TimelineReducer`、会话持久化与 Chat UI 完全与具体 Harness 解耦。

### 3.2 三端接入方式对比

| Harness | 默认启动命令（参考 OpenIDEA `provider.rs`） | 协议代际 | 登录命令 | 特有注意项 |
| --- | --- | --- | --- | --- |
| **Claude Code** | `npx -y @agentclientprotocol/claude-agent-acp@0.97.0`（支持配置本地已安装二进制覆盖） | **ACP v2**（兼容 v1） | `claude auth login` | 必须实现 ACP v2 → v1 归一化（`state_update`、`tool_call_content_chunk` 等）；`AskUserQuestion` 以 `elicitation/create` 表单形态下发；`npx` 依赖 Node.js 且首次需联网拉取；模式含 `default` / `plan` / `acceptEdits` / `bypassPermissions` |
| **Codex** | `npx -y @agentclientprotocol/codex-acp@2.3.0`（支持配置本地已安装二进制覆盖） | ACP v1 / v2 | `codex login` | 技能命令通常带 `$` 前缀（参考 `config.rs`）；模式含 `read-only` / `ask` / `auto` / `full-access`；同样依赖 Node.js/`npx` 或本地二进制 |
| **AGY（Google Antigravity）** | `agy acp` | **ACP v1**（CLI 原生内置） | `agy login` | 直接调用 `agy` CLI，不依赖 `npx`；Windows 下部分工具路径需做格式规范化（参考 `tool_diff.rs`）；用量查询后续可选调用 `agy` CLI 的 usage 命令 |

> **说明**：OpenIDEA 的内置定义中保留了 `claude-acp`、`codex-acp`（仅从默认 UI 列表中隐藏，因为 OpenIDEA 额外维护了原生 `claude` stream-json 与 `codex app-server` 驱动），而 `antigravity-acp` 本身就是纯 ACP 驱动。我们在 `plugin-openair` 中可直接使用这三个官方 ACP 入口。

### 3.3 纯 ACP 相对原生驱动的能力覆盖与取舍

| 能力 | 纯 ACP 支持情况 | 说明与应对 |
| --- | --- | --- |
| 流式文本 / 思考过程 | ✅ 完整支持 | `agent_message_chunk` / `agent_thought_chunk` |
| 工具调用 / 终端输出 / Diff | ✅ 完整支持 | `tool_call` / `tool_call_update` / `tool_call_content_chunk` / `terminal_*` |
| Plan 计划清单 | ✅ 完整支持 | `plan` / `plan_update` |
| 权限审批（Allow/Reject） | ✅ 完整支持 | `session/request_permission` |
| 表单问答 / AskUserQuestion | ✅ 完整支持 | `elicitation/create`（form / url） |
| 模型 / 模式 / 思考强度动态探测与切换 | ✅ 完整支持 | `session/new` `configOptions` + `session/set_config_option` |
| 斜杠命令、图片/文件上下文 | ✅ 完整支持 | `available_commands_update` + `promptCapabilities` |
| 取消当前回合 | ✅ 完整支持 | `session/cancel` |
| 会话恢复 / 分支 / 外部会话导入 | ✅ 完整支持 | `session/load` / `session/resume` / `session/fork` / `session/list` |
| Subagent 子会话 | ✅ 完整支持 | `subagent_update` / `session_message` |
| MCP 服务器透传 | ✅ 完整支持 | `session/new` `mcpServers` |
| 回合中引导（Mid-turn Steering） | ⚠️ 视 Agent 声明 | 仅在声明 `_session/steering` 时启用；否则统一降级为标准的 **Queue（排队发送）** 或 **Stop 并发送** |
| 冷启动速度（`npx`） | ⚠️ 首次较慢 | 提供本地路径探测、设置页自定义路径、可选插件托管 npm prefix 安装与缓存 |
| 极少数私有字段（如 Claude Statusline / 细粒度账户限额） | ⚠️ 暂缺 | 首期不需要；底层抽象保留 `AgentDriver` 接口，未来如需原生驱动可平滑扩展 |

---

## 4. `plugin-openair`（CLion 插件）总体架构设计

### 4.1 技术栈与平台兼容
- **插件后端**：Kotlin 2.x + JDK 21 + Gradle + IntelliJ Platform Gradle Plugin 2.x。
- **目标平台**：CLion 2026.3+（`sinceBuild = "263"`）；开发/调试阶段通过 IntelliJ Platform Gradle Plugin 2.x 的 `local(...)` 直接复用本机已安装的 CLion（与随附 JetBrains Runtime）免重复下载 IDE 分发包；`plugin.xml` 仅强制依赖 `com.intellij.modules.platform`，`Git4Idea` 与 `org.jetbrains.plugins.terminal` 保持可选依赖，天然兼容 CLion / IDEA / PyCharm 等 IDE。
- **Chat UI 前端**：React 19 + TypeScript + Vite（构建为静态资源打入插件 JAR，经由 JCEF 本地自定义 Scheme 离线加载，**不监听任何本地 TCP 端口**）。

### 4.2 UI 架构选型决策：Hybrid 混合架构

| 维度 | 方案 A：Hybrid（Native 侧栏 + JCEF React/TS 编辑区）✅ **推荐** | 方案 B：纯 Swing / Compose Multiplatform (Jewel) |
| --- | --- | --- |
| 侧栏与原生集成 | 侧栏、设置页、Diff 查看器、右键菜单全原生 Swing/IntelliJ 组件，完美贴合 CLion 外观与 VFS/Action 体系 | 全原生 |
| Chat UI 还原度与质感 | 极高：直接复用现代 Web 生态实现流式 Markdown、代码高亮、ANSI 渲染、内联 Diff、可折叠卡片、平滑动画、富文本 `@`/`/` 输入框与图片粘贴 | 中低：Swing 处理复杂富文本/流式重排/图片粘贴/代码块体验成本极高；Jewel 生态仍相对年轻，Markdown/Diff 组件打磨成本高 |
| 开发与迭代效率 | 高，前后端职责清晰，且可参考/对齐 OpenIDEA 前端交互与视觉设计 | 低 |
| 主要代价 | 需处理 JCEF 资源释放、内存控制、快捷键冲突与主题变量注入 | 视觉与交互体验受限，开发周期长 |

**决策**：采用 **方案 A（Hybrid 混合架构）**：
- **Native Kotlin/Swing 负责**：右侧 ToolWindow（Session 列表）、`Settings > Tools > OpenAir` 设置页、原生 `DiffManager` 对比视图、编辑器/项目树右键菜单、快捷键分发、VFS 刷新与文件跳转。
- **JCEF + React/TS 负责**：编辑区中的 **New Task 页** 与 **Session Chat UI** 标签页，通过 `FileEditorProvider` + 自定义 `LightVirtualFile`（如 `OpenAirVirtualFile`）挂载。
- **离线加载与主题联动**：注册 `CefSchemeHandlerFactory`（如 `http://openair.local/`）直接从插件 ClassLoader 提供前端构建产物；监听 `LafManagerListener` 与 `EditorColorsManager`，将 CLion 当前主题颜色与字体实时注入为 WebView CSS Variables（完美适配 Islands Light、Darcula 与 New UI）。

### 4.3 四层模块架构与目录规划

```mermaid
flowchart TB
  subgraph L4["IDE 适配层 (com.openair.ide)"]
    TW["OpenAirToolWindowFactory\n(Native Swing 侧栏)"]
    ED["OpenAirFileEditorProvider\n(NewTask / Session Tab)"]
    BR["WebviewBridge & LocalSchemeHandler\n& ThemeSyncService"]
    ACT["Actions & Keymaps\n(NewTask / SendToAgent / Focus / CycleEffort)"]
    SET["OpenAirSettingsConfigurable"]
  end

  subgraph L3["WebView 前端层 (webview/)"]
    HV["HomeView (New Task)"]
    SV["SessionView (Header + Stream + Composer)"]
    CMP["Markdown / ThoughtFold / ToolCard\n/ InlineDiff / Plan / Permission"]
  end

  subgraph L2["会话与领域层 (com.openair.session / vcs)"]
    TM["TaskManager (Project Service)\n状态机 / Queue / Idle Release"]
    TR["TimelineReducer\n(session/update → AgentEntry)"]
    ST["TaskStore\n(PathManager.systemPath/openair/...)"]
    VCS["ChangeTracker / WorktreeManager\n/ NativeDiffOpener"]
  end

  subgraph L1["ACP 协议层 (com.openair.acp)"]
    ENV["ShellEnvResolver (Login Shell PATH)"]
    RPC["JsonRpcTransport (stdio NDJSON)"]
    DIA["AcpDialect & AcpNormalizer (v1 / v2)"]
    CLI["AcpClient & ProviderRegistry"]
    DISC["ModelDiscoveryService (15min TTL Cache)"]
  end

  TW --> TM
  ED --> BR
  BR <--> L3
  ACT --> TM
  ACT --> BR
  SET --> CLI
  TM --> TR
  TM --> ST
  TM --> VCS
  TM --> CLI
  CLI --> DIA
  CLI --> DISC
  DIA --> RPC
  RPC --> ENV
```

**推荐目录结构**：
```text
plugin-openair/
├── docs/
│   └── design-and-roadmap.md
├── build.gradle.kts
├── settings.gradle.kts
├── src/main/
│   ├── resources/
│   │   ├── META-INF/plugin.xml
│   │   └── webview/                    # Vite 构建产物（构建时复制）
│   └── kotlin/com/openair/
│       ├── acp/
│       │   ├── ShellEnvResolver.kt     # 登录 shell PATH/ENV 解析与缓存
│       │   ├── JsonRpcTransport.kt     # NDJSON stdio 传输、请求超时、取消、stderr 环形缓冲
│       │   ├── AcpDialect.kt           # v1/v2 协商与请求/响应转换
│       │   ├── AcpNormalizer.kt        # v2 session/update 归一化为 v1 语义
│       │   ├── AcpClient.kt            # 封装 initialize / session/* / prompt / cancel
│       │   ├── ProviderRegistry.kt     # Claude Code / Codex / AGY 预设与自定义覆盖
│       │   └── ModelDiscoveryService.kt# 免 Prompt 探测模型、思考强度、模式与命令（缓存）
│       ├── session/
│       │   ├── Models.kt               # AgentTask, AgentEntry, AgentConfigOption 等数据模型
│       │   ├── TimelineReducer.kt      # session/update 折叠为结构化时间线（64KB 截断）
│       │   ├── TaskManager.kt          # Project 级任务状态机、40ms 批量推送、空闲释放
│       │   └── TaskStore.kt            # JSON 持久化（系统缓存目录，不污染项目 Git）
│       ├── vcs/
│       │   ├── ChangeTracker.kt        # 按任务/回合追踪文件改动与回滚快照
│       │   ├── WorktreeManager.kt      # Git worktree 隔离（M4）
│       │   └── NativeDiffOpener.kt     # 调用 IntelliJ DiffManager 展示原生对比
│       └── ide/
│           ├── toolwindow/
│           │   └── OpenAirToolWindowFactory.kt
│           ├── editor/
│           │   ├── OpenAirVirtualFile.kt
│           │   ├── OpenAirFileEditorProvider.kt
│           │   └── OpenAirChatEditor.kt
│           ├── bridge/
│           │   ├── BridgeProtocol.kt
│           │   ├── WebviewBridge.kt
│           │   ├── LocalResourceSchemeHandler.kt
│           │   └── ThemeSyncService.kt
│           ├── actions/
│           │   ├── NewTaskAction.kt
│           │   ├── SendToAgentAction.kt
│           │   ├── FocusComposerAction.kt
│           │   └── CycleThoughtLevelAction.kt
│           └── settings/
│               └── OpenAirSettingsConfigurable.kt
└── webview/
    ├── package.json
    ├── vite.config.ts
    └── src/
        ├── bridge/client.ts            # 类型化 Web ↔ Host 通信
        ├── styles/tokens.css           # 映射到 CLion 注入的 CSS Variables
        ├── views/HomeView.tsx          # New Task 编辑页
        ├── views/SessionView.tsx       # Chat UI 编辑页
        └── components/                 # Markdown / ThinkingFold / ToolCard / InlineDiff / Composer / ContextMeter
```

### 4.4 关键交互链路
1. **侧栏选择 Session**：用户点击侧栏任务 → `FileEditorManager.openFile(sessionVirtualFile, true)` → 若对应 Tab 已存在则直接激活，否则创建 `OpenAirChatEditor` 加载并回放本地 `TaskStore` 中的历史时间线。
2. **新建任务流转**：点击侧栏「+」或快捷键 → 打开 `NewTaskVirtualFile`（单例复用）→ 填写 Prompt 并选择 Harness/模型/模式 → 点击发送后创建 `AgentTask`，在后台拉起 ACP 进程并平滑打开/切换为该任务的 `SessionVirtualFile` Tab。
3. **代码 ↔ Chat 互跳**：
   - Chat 中点击文件路径或行号 → WebView 发 `openFile({ path, line, col })` → Kotlin 调用 `OpenFileDescriptor(project, vFile, line, col).navigate(true)`。
   - 编辑器或 Project View 选中代码/文件右键「Send to Agent」→ 格式化为 `@relative/path#Lstart-end` → 注入当前活跃或最近聚焦的 Chat Composer。
4. **本地数据存储位置**：所有任务记录、模型缓存、会话元数据统一保存在 `PathManager.getSystemPath()/openair/<projectHash>/`，**绝不写入用户项目仓库目录**。

---

## 5. 分阶段里程碑规划（M0 ~ M4）

### M0：工程脚手架与双向通信验证（预计 0.5–1 周）
- **目标**：跑通 Kotlin 插件 + React/Vite 联合构建，验证 CLion 沙箱中「侧栏 + 编辑区 JCEF Tab + 主题联动」核心链路。
- **核心交付物**：
  - Gradle + IntelliJ Platform Gradle Plugin 2.x 工程骨架与 `plugin.xml`。
  - `webview/` Vite + React 19 + TypeScript 最小工程，构建产物自动打入插件资源。
  - 空壳右侧 `OpenAir` ToolWindow（含「Open New Task」「Open Sample Session」按钮）。
  - `OpenAirVirtualFile` + `OpenAirFileEditorProvider` + `OpenAirChatEditor`（编辑区可打开多个 Tab，图标与标题随状态更新）。
  - `LocalResourceSchemeHandler`（纯本地离线加载）+ `WebviewBridge`（双向类型化 RPC，支持 Promise 请求/响应与事件推送）+ `ThemeSyncService`（CLion Light/Dark 主题切换实时同步 CSS 变量）。
- **验收标准**：
  - `./gradlew runIde` 启动 CLion 后，点击侧栏可在编辑区打开 Chat Tab。
  - 前端按钮可调用 Kotlin 方法并返回结果；Kotlin 可定时向前端推送模拟流式文本。
  - 在 CLion 中切换浅色/深色主题时，编辑区 Chat UI 配色即时同步无白屏闪烁。

### M1：ACP 协议核心引擎与三端 Harness 接入（预计 1.5–2 周）
- **目标**：在纯 Kotlin 后端完整跑通 Claude Code、Codex、AGY 三个 Harness 的 ACP 通信、能力探测与时间线折叠。
- **核心交付物**：
  - `ShellEnvResolver`：从用户登录 shell（`zsh -ilc` / `bash -lc`）探测并缓存 `PATH` 与环境变量，解决 macOS/Linux GUI 启动找不到 CLI 的问题。
  - `JsonRpcTransport`：管理子进程生命周期（stdio NDJSON 编解码、请求 ID/取消、stderr 环形缓冲、销毁时清理整个进程组避免僵尸进程）。
  - `AcpDialect` & `AcpNormalizer`：实现 ACP v1/v2 协商与 v2 → v1 归一化（对齐 OpenIDEA `acp/mod.rs` 与 `acp/normalize.rs` 核心语义）。
  - `AcpClient` & `ProviderRegistry`：内置 Claude Code、Codex、AGY 预设，支持自定义可执行路径与额外参数。
  - `ModelDiscoveryService`：免 Prompt 临时 `session/new`（`ephemeral`、空 `mcpServers`）探测并缓存模型、思考强度、模式与斜杠命令。
  - `TimelineReducer`：将 `session/update` 折叠为结构化 `AgentEntry`（含 64KB 尾部截断）。
  - 单元测试：参考 OpenIDEA 的 JSONL 录包测试思路，编写 ACP v1/v2 握手、流式消息、工具调用、权限审批与取消的自动化测试。
- **验收标准**：
  - 单元测试全部通过（覆盖 v1/v2 两种响应形态与异常退出）。
  - 本地集成测试可分别连接真实的 `claude-agent-acp`、`codex-acp`、`agy acp` 完成一轮问答并正确输出模型列表与折叠后的时间线。

### M2：核心 Chat UI 与侧栏 Session 管理 — 可用 MVP（预计 2 周）
- **目标**：完成日常可用的多会话管理与高质量 Chat UI，达到可替代原生 Air 插件 TUI 的最小可用版本（MVP）。
- **核心交付物**：
  - **后端**：`TaskManager`（任务状态机、40ms 批量推送、Queue 排队、Stop 取消、5 分钟空闲进程释放、会话恢复 `session/load` / `session/resume`）与 `TaskStore` 本地持久化。
  - **Native 侧栏 ToolWindow**：按状态分组（等待输入 / 运行中 / 待审阅 / 失败 / 已归档）、置顶、实时搜索、未读计数角标、右键菜单（打开/重命名/置顶/归档/删除）。
  - **New Task 编辑页**：居中 Prompt 输入框、三端 Harness 切换、模型/模式/思考强度选择器、版本与登录状态提示。
  - **Session Chat UI 编辑页**：
    - 顶部紧凑 Header（Agent 图标、模型、分支显示、状态标签）。
    - 对话流：流式 Markdown（含语法高亮与一键复制）、可折叠 Thinking（流式自动展开、完成后折叠并显示耗时）、Tool 卡片（图标/状态/耗时/ANSI 彩色终端输出）、Plan 进度列表、内联权限审批卡片（Allow Once / Always / Reject）。
    - 智能贴底滚动（向上滚动查看历史时不强行拉回底部）。
    - Composer：快捷切换模型/模式/思考强度、运行中排队发送（Queue 编辑/删除）、Stop 停止按钮。
- **验收标准**：
  - 可在 CLion 中使用 Claude Code、Codex、AGY 任一 Harness 对真实 C++/CMake 项目进行多轮对话与代码修改。
  - 可同时打开多个 Session Tab 并行运行、自由切换。
  - 重启 CLion 后历史会话完整恢复，再次发消息可延续原会话上下文。

### M3：CLion IDE 深度集成与日常工作流融合（预计 1.5–2 周）
- **目标**：打通 Chat UI 与 CLion 编辑器、项目视图、Diff、终端及设置页的无缝协同。
- **核心交付物**：
  - **上下文与输入增强**：`@` 文件引用补全（基于 IntelliJ `FilenameIndex` / 项目文件列表）、`/` 斜杠命令补全（来自 `available_commands_update`）、图片粘贴与附件上传（按 `promptCapabilities.image` 能力启用）。
  - **编辑器双向联动**：编辑器与 Project View 右键「Send to Agent」（携带 `@relative/path#Lstart-end`）；Chat 中文件路径/行号点击跳转 CLion 编辑器并高亮定位。
  - **变更审查与 VFS 同步**：工具调用内联 Diff 预览；Header 提供「Show Changes」改动文件列表；点击调用 CLion 原生 `DiffManager` 对比前后版本，支持单文件回滚；工具执行完成与回合结束后自动触发 `VfsUtil.markDirtyAndRefresh` 同步编辑区内容。
  - **设置页（`Settings > Tools > OpenAir`）**：配置三端可执行文件路径、额外环境变量、默认审批模式、空闲释放时长；提供 CLI 安装/登录状态检测与「在 CLion 终端中打开登录命令」快捷按钮。
  - **快捷键与查找**：新建任务、聚焦 Chat 输入框、循环切换思考强度、Chat 内 `Cmd+F` / `Ctrl+F` 搜索。
- **验收标准**：
  - 编辑器选中 C++ 函数右键可一键发送到当前 Session；点击回复里的 `src/main.cpp:42` 精准跳转到 CLion 编辑器对应行。
  - Agent 修改文件后 CLion 编辑器内容立即刷新无过期提示，原生 Diff 窗口可完整审查与回滚改动。

### M4：进阶能力、性能优化与发布质量保障（预计 1.5–2 周）
- **目标**：补齐 OpenIDEA 的高阶体验，强化长会话性能与稳定性，达到长期稳定使用及开源发布标准。
- **核心交付物**：
  - **Git Worktree 隔离**（可选依赖 `Git4Idea` + git CLI）：新建任务可选 Current Workspace 或 New Worktree（创建 `agent/<task>` 分支），任务结束后支持合并/应用改动或随任务删除工作树。
  - **高级对话能力**：Subagent 子会话卡片与下钻浏览；ACP `elicitation/create` 表单与 `AskUserQuestion` 交互卡片；上下文用量圆环（`usage_update`）；消息编辑/回滚至此/从此处创建分支对话（`session/fork`）。
  - **生态互通**：外部终端会话导入（ACP `session/list`）；MCP 服务器透传配置（`mcpServers`）。
  - **性能与可靠性**：长对话离屏渲染优化（行高缓存 + `IntersectionObserver` / 虚拟化）；多 JCEF Tab 内存治理（可选闲置卸载/按需重载）；Agent 异常退出与网络中断恢复提示；CI 构建与 `./gradlew verifyPlugin` 插件兼容性校验。
- **验收标准**：
  - 100+ 轮长对话滚动与流式输出流畅无明显掉帧。
  - Worktree 隔离任务不污染主工作区，改动可清晰审查与合并。
  - `./gradlew buildPlugin verifyPlugin` 零错误通过，可生成标准 ZIP 插件包在真实 CLion 中安装运行。

---

## 6. 关键技术风险与应对策略

| 风险 | 影响 | 应对策略 |
| --- | --- | --- |
| **GUI 启动丢失 PATH / ENV**（macOS / Linux） | 找不到 `node`、`npx`、`agy`、`claude`、`codex` 或登录态失效 | 启动时通过用户登录 shell 解析并缓存环境；设置页提供显式自定义可执行路径与环境变量覆写。 |
| **`npx` 启动慢或离线失败** | `claude-agent-acp` / `codex-acp` 首次拉取卡顿或无网失败 | 启动时实时展示 stderr 与连接进度；支持自动检测全局安装副本并允许配置本地路径或托管 npm cache 目录。 |
| **JCEF 内存占用与快捷键冲突** | 打开过多 Session Tab 内存上升；`Cmd+C/V/F/L` 被 IDE 或 WebView 抢占 | 关闭 Tab 时立即 `Disposer.dispose()` 释放 JCEF；隐藏 Tab 暂停 React 渲染更新；M4 增加闲置 Tab 卸载机制；在 `OpenAirChatEditor` 中精细控制快捷键透传与焦点边界。 |
| **Agent 改动文件与 CLion VFS 不同步** | CLion 编辑器仍显示旧代码或弹出磁盘冲突提示 | 在文件写入工具完成与回合结束时主动触发 `VfsUtil.markDirtyAndRefresh`（非阻塞异步刷新）。 |
| **ACP v1/v2 协议持续演进** | 不同版本适配器字段细节不一致 | 将协议差异严格隔离在 `AcpDialect` 与 `AcpNormalizer` 两层中，使用真实录包 JSONL 做回归测试。 |
| **Windows 路径与进程树清理** | 路径分隔符异常、取消后子进程残留 | 参考 OpenIDEA `tool_diff.rs` 规范化路径；进程启动与停止按进程组清理，退出 IDE 时确保全部回收。 |

---

## 7. 已确认决策记录（M0 启动前置）

| 决策项 | 确认结论 |
| --- | --- |
| **目标 CLion 版本基线** | CLion 2026.3+（`sinceBuild = "263"`），本机已安装；开发调试复用本机 CLion 与随附 JBR（JDK），Gradle 使用 Wrapper。 |
| **UI 技术路线** | 采用 **Hybrid 混合架构（Native Kotlin/Swing 侧栏 + JCEF React 19/TypeScript 编辑区 Chat UI）**，兼顾原生 IDE 集成与 OpenIDEA Chat UI 质感。 |
| **Harness 启动策略** | `claude-agent-acp` / `codex-acp` 默认通过 `npx` 固定版本启动，并支持在设置页指定本地已安装二进制路径；`agy` 直接调用本地 `agy acp`。 |

---

## 参考：OpenIDEA 核心源码索引

以下路径均位于 `/Users/zhangyanan/code/opensource/openidea`：
- 产品文档：[docs/zh/guide/agents.mdx](file:///Users/zhangyanan/code/opensource/openidea/docs/zh/guide/agents.mdx)
- 后端引擎入口与任务管理：[crates/ide-agent/src/lib.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/lib.rs)
- 内置 Harness 与启动解析：[crates/ide-agent/src/provider.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/provider.rs)
- ACP v1/v2 协议协商：[crates/ide-agent/src/acp/mod.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/acp/mod.rs)
- ACP v2 → v1 归一化：[crates/ide-agent/src/acp/normalize.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/acp/normalize.rs)
- 免 Prompt 能力与模型探测：[crates/ide-agent/src/acp/discover.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/acp/discover.rs)
- 数据模型与 IPC 类型：[crates/ide-agent/src/model.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/model.rs)
- 时间线折叠逻辑：[crates/ide-agent/src/timeline.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/timeline.rs)
- 主会话与 Subagent 管理：[crates/ide-agent/src/conversation.rs](file:///Users/zhangyanan/code/opensource/openidea/crates/ide-agent/src/conversation.rs)
- 前端注册入口：[src/features/agents/index.ts](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/index.ts)
- 侧栏工具窗口：[src/features/agents/AgentsView.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/AgentsView.tsx)
- 新建任务页：[src/features/agents/HomeEditor.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/HomeEditor.tsx)
- 对话标签页容器：[src/features/agents/SessionEditor.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/SessionEditor.tsx)
- 对话头部 / 流 / 输入区 / 工具与消息渲染：
  - [src/features/agents/session/SessionHeader.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/session/SessionHeader.tsx)
  - [src/features/agents/session/Stream.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/session/Stream.tsx)
  - [src/features/agents/session/SessionComposer.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/session/SessionComposer.tsx)
  - [src/features/agents/session/toolEntries.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/session/toolEntries.tsx)
  - [src/features/agents/session/messages.tsx](file:///Users/zhangyanan/code/opensource/openidea/src/features/agents/session/messages.tsx)
