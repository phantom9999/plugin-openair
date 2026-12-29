# OpenIDEA「智能体」设置调研与 OpenAir 接入参考

本文依据 OpenIDEA `main` 的提交 `4a2d2164fb300cf03887681357ce5b5ee038f727`，结合设置页组件、CSS 和官方中文指南，记录桌面端「设置 → 智能体」的页面、控件、交互和数据边界。视觉描述来自界面源码，未在 OpenIDEA 客户端中逐页实测。文中的尺寸是上游实现参数，OpenAir 接入建议基于当前工作区代码。[页面注册][up-pages] · [设置页树][up-tree] · [中文界面翻译][up-zh] · [智能体指南][up-guide]

## 1. 页面结构

「智能体」有 **12 个功能页**。其中 10 个直属于「智能体」，另外 2 个在「MCP」目录下。`agents.mcp` 用来分组，进入该节点可以导航到子页。「常规」由通用设置模块注册，其余功能页由智能体模块注册。下表按导航树顺序排列。[页面注册][up-pages] · [常规页定义][up-general] · [设置页树][up-tree]

| 导航名称 | 设置页 ID | 主体布局 | 显式项目作用域 |
| --- | --- | --- | --- |
| 常规（General） | `agents.chat` | 分节表单 | 全局 |
| 模型提供商（Providers） | `agents.modelServices` | 提供商列表 + 配置详情 | 全局 |
| 编程智能体（Coding Agents） | `agents.list` | 智能体列表 + 安装与启动详情 | 全局 |
| 权限（Permissions） | `agents.policy` | 审批下拉框 + 命令规则编辑器 | 全局 / 此项目 |
| 规则与记忆（Rules & Memory） | `agents.memory` | 分段切换 + 文件列表与详情 | 全局 / 此项目 |
| Swarm | `agents.swarm` | 主机与成员模型分节表单 | 全局 / 此项目 |
| 技能（Skills） | `agents.skills` | 分组技能列表 + 详情 | 全局 / 此项目 |
| MCP → 外部服务器（External Servers） | `agents.mcp.servers` | 已安装 / 注册表 + 列表与详情 | 全局 / 此项目 |
| MCP → IDE 服务器（IDE Server） | `agents.mcp.server` | 连接表单 + 工具列表 | 全局 |
| Agent 插件（Agent Plugins） | `agents.plugins` | 已安装 / 市场 + 列表与详情 | 全局 / 此项目 |
| 自动化（Automations） | `agents.automations` | 调度状态条 + 分节表单 | 全局 |
| 可观测性（Observability） | `agents.observability` | 分节表单 + 打开分析页按钮 | 全局 |

「此项目」切换由页面声明，并在有项目上下文时显示。它说明当前编辑层级。页内还可能展示来自其他层级或智能体原生目录的条目。全局设置可为多个项目提供默认值，项目层的数据按具体页面的规则生效，例如权限页的项目屏蔽规则会追加到全局规则。[设置窗口][up-dialog] · [权限页][up-policy] · [外部 MCP 指南][up-mcp-external-guide]

## 2. 共用样式与交互

### 窗口与导航

- **外层布局**。左侧上方是设置搜索框，下方是可展开的设置树。右侧从上到下是面包屑、页面内容和应用区。桌面端导航分栏默认占 `22.5%`，最小 `160px`，最大 `40%`，分隔线可拖动并记住宽度。支持项目作用域的页面在标题区有分段切换，附近显示该层级的保存说明。[设置窗口][up-dialog] · [窗口样式][up-dialog-css]
- **搜索与导航状态**。设置搜索匹配页面名、关键词和已注册的选项标签，保留结果所在的分组，可高亮匹配字段并滚动到首个匹配项。面包屑中的父级可以点击。列表型页面还有自己的条目搜索和来源筛选。[设置页树][up-tree] · [设置窗口][up-dialog]
- **表单页**。按任务分节，节标题和细分隔线建立层级。描述文字使用较弱的前景色。下拉框、数字输入和短文本使用整齐的标签列与控件列，复选框自带标签，列表或预览可以独占一行。共用 CSS 以内容栏宽度处理窄布局，`480px` 和 `440px` 附近针对标签及字段对齐做调整。[表单组件][up-form] · [表单样式][up-form-css]
- **列表与详情页**。左栏顶部是条目搜索、添加和筛选，其下为分组列表。列表行通常显示名称、次要信息、图标和状态，长内容省略。右栏显示选中条目的标题、主要操作、字段和分节详情。两栏分别滚动，中间可拖动。共用布局默认给列表 `40%`，范围 `140px` 至 `56%`，详情栏最小 `35%`。模型提供商页面将列表初始比例设为 `30%`。编程智能体有自己的分栏样式。[共用分栏][up-master] · [分栏样式][up-master-css] · [提供商页][up-providers] · [编程智能体样式][up-agents-css]
- **状态与主题**。背景、边框、前景色、选中态和焦点环走主题变量。细边框、次要文字和紧凑的状态标签用于区分信息层级。警告和错误使用对应的反馈底色及图标，状态同时有文字。列表为空、搜索无匹配、暂未选中、探测中和失败各有自己的界面状态。[窗口样式][up-dialog-css] · [分栏样式][up-master-css] · [智能体通用页样式][up-agent-page-css]
- **保存行为**。普通字段通过设置窗口的应用、确定与重置处理。提供商配置应用后供新会话使用。外部 MCP 的增删改、技能运行模式和 Agent 插件状态在各自的页面操作后即时保存，页脚说明了这一点。工具探测、安装、暂停计划等动作各有单独触发入口。[设置窗口][up-dialog] · [提供商页][up-providers] · [外部 MCP 页][up-external] · [技能页][up-skills] · [插件页][up-plugins]

## 3. 逐页说明

以下线框图展示桌面设置窗口右侧内容区。分栏和控件的位置为示意。

### 3.1 常规

- **功能**。会话恢复区有断网自动重试窗口、重新打开项目时如何处理被打断的任务、空闲多久停止可恢复智能体，以及关闭含运行任务的窗口前是否确认。空闲默认 5 分钟，支持 `0–1440` 分钟，`0` 关闭该行为。另有编辑器内改动审查、发送键、运行中排队或立即发送、附带当前文件、语音听写与朗读、工具调用和思考过程显示、工具输出展开、流式文字和会话宽度。会话信息可分别开关上下文用量、用量限额和费用。Claude Code 状态行、对话正文与代码字体有各自分组。[常规页定义][up-general] · [默认设置][up-defaults] · [智能体指南][up-guide]
- **样式**。单列滚动表单。发送与会话恢复里混用下拉框和数值框，布尔选项是复选框及说明行。对话和代码字体各自提供字体选择、回退字体和字号，沿用通用表单对齐。[常规页定义][up-general] · [表单样式][up-form-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 常规                                                                    |
+----------------------------------------------------------------------------------+
| 会话恢复                                                                         |
|   断网重试窗口 [下拉]     重新打开项目后的恢复方式 [下拉]                        |
|   空闲释放 [分钟]         [ ] 关闭有运行任务的窗口前确认                         |
+----------------------------------------------------------------------------------+
| 审查                                                                             |
|   [ ] 在编辑器中审查改动                                                         |
+----------------------------------------------------------------------------------+
| 发送与语音                                                                       |
|   发送键 [下拉]           智能体工作时发送 [下拉]                                |
|   [ ] 附带当前文件        听写、朗读语音和速度                                   |
+----------------------------------------------------------------------------------+
| 会话与外观                                                                       |
|   工具调用 [下拉]         思考过程 [下拉]                                        |
|   [ ] 展开输出  [ ] 平滑流式文字  [ ] 适应窗口宽度                               |
|   [ ] 优化提示词按钮                                                             |
|   会话信息      [ ] 上下文用量  [ ] 限额  [ ] 费用                               |
|   Claude Code   [ ] 显示状态行                                                   |
|   正文字体 / 代码字体    [字体] [回退字体] [字号]                                |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。可直接迁移已有空闲释放输入框。发送行为对应 `TaskManager` 的队列及 Webview composer。对话显示设置应由宿主提供给 Webview，涉及重试、恢复或改动审查的选项需要先接到真实的任务生命周期或审查流程。[OpenAir 设置页][oa-settings-ui] · [任务管理器][oa-tasks] · [输入框][oa-composer]

### 3.2 模型提供商

- **功能**。添加预设或自定义服务，填写显示名、Base URL、API Key 和默认协议。高级区配置各协议路径前缀和测试超时。New API 预设支持粘贴连接 JSON。测试连接只查询模型列表，可以从返回列表选择或手填模型 ID，再按模型设协议和启用状态。单独的测试模型操作须确认，并会发送短提示词。提供商可复制，复制时不携带密钥。编程智能体页面负责把兼容的模型服务绑定到某个 CLI。[提供商页][up-providers] · [模型服务指南][up-providers-guide]
- **样式**。左侧是可搜索的服务列表及添加按钮，列表副标题显示启用模型数。右侧顶部为服务名及复制、删除按钮，中部是连接表单和折叠的高级区，底部是可用模型及已添加模型列表。模型行容纳启用态、等宽模型 ID、协议和测试等操作，窄容器内表单和模型行改为更紧凑的排列。[提供商页][up-providers] · [提供商样式][up-providers-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 模型提供商                                                              |
+---------------------------------+------------------------------------------------+
| [搜索提供商]    [+]             | 服务 A                     [复制] [删除]       |
|                                 |                                                |
| 提供商列表                      | 名称       [输入]                              |
|   服务 A                        | Base URL   [输入]                              |
|   已启用 3 个模型               | API Key    [密码输入]                          |
|                                 | 协议       [下拉]                              |
|   服务 B                        |                                                |
|   已启用 1 个模型               | ▸ 高级：路径前缀、超时                         |
|                                 | [测试连接]   可用模型列表                      |
|                                 | [模型 ID] [添加模型]                           |
|                                 | 已添加模型   [启用] [协议] [测试]              |
+---------------------------------+------------------------------------------------+
| 页脚：在「编程智能体」关联提供商，应用后供新会话使用                             |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。当前 `ProviderRegistry` 的 Provider 表示可启动的智能体，`ModelDiscoveryService` 从临时 ACP 会话无提示探测模型。若增加独立的 API 服务实体，要按 Claude Code、Codex、AGY 的配置能力分别验证其接入方式和协议，将密钥存入 IDE 凭据存储。继续区分 ACP 模型发现、服务端列模型和发送测试提示词这三种操作。[ProviderRegistry][oa-provider] · [模型发现][oa-discovery]

### 3.3 编程智能体

- **功能**。搜索并查看内置、自定义及 ACP Registry 中的智能体。支持检测 CLI、安装或更新受支持的 CLI、查看已登录账号和登录入口、复制配置、添加自定义 ACP 智能体及导入 `acp.json`。选中的条目提供启动命令预览、可执行文件覆盖、附加实参、环境变量，以及适用的新任务默认选项和选择器显隐。能安装、登录、选账号或绑定模型服务的范围随智能体变化。[编程智能体页][up-agents] · [智能体管理指南][up-agents-guide]
- **样式**。左栏分组列出带图标的智能体，支持搜索和空结果提示。右栏标题区放图标、版本或来源提示和主操作，安装时显示进度与错误。下方按 CLI 版本、登录、新任务、启动分节，启动命令以等宽文本显示，路径输入旁有浏览或重置。[编程智能体页][up-agents] · [编程智能体样式][up-agents-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 编程智能体                                                              |
+---------------------------------+------------------------------------------------+
| [搜索智能体]                    | 选中智能体   版本 / 来源    [安装或更新]       |
|                                 | 进度或错误（执行安装时）                       |
| 内置智能体                      |                                                |
|   Claude Code                   | CLI 版本     已检测版本与来源                  |
|   Codex                         | 登录         账号信息 / [登录]                 |
|   …                             | 新任务       [ ] 在选择器显示                  |
|                                 |              [默认模型] [其他可用选项]         |
| 自定义 / ACP 注册表             | 启动         命令预览                          |
|   [+ 添加自定义智能体]          |              [可执行文件] [浏览] [重置]        |
|   [导入 acp.json]               |              [附加实参] [环境变量]             |
|                                 |              [模型提供商] [模型]               |
+---------------------------------+------------------------------------------------+
```

- **OpenAir 接入**。现有各智能体标签页已具备 PATH 检测、自定义可执行文件、附加参数、环境变量和终端登录入口。可改为左侧列表和右侧详情，复用 `ProviderRegistry`、`ShellEnvResolver`、参数解析及登录回退，保留现有 `providers.json` 的覆盖合并行为和直接启动 ACP 二进制的默认流程。选择默认模型前需确认 ACP 实际返回的配置项，安装或注册表集成有独立的执行链路。[OpenAir 设置页][oa-settings-ui] · [ProviderRegistry][oa-provider] · [贡献指南][oa-guide]

### 3.4 权限

- **功能**。全局页设置新任务开始时的审批模式，以及允许和屏蔽命令模式。项目页只编辑该项目追加的屏蔽规则。规则启用时，屏蔽优先于允许，模式支持 `*` 与 `?`，页面注明含替换、重定向或变量赋值的命令仍会请求审批。启用跳过审批模式时，页面提示命令规则会跳过。[权限页][up-policy]
- **样式**。上方是审批下拉框，下面的全局允许和屏蔽规则各有标题、解释和可编辑列表，宽界面并排，内容宽度低于 `580px` 时改为上下排列。跳过审批时有带图标的警告条，规则区降低视觉强调。项目页为单列，读取失败时提供重试入口。[权限页][up-policy] · [权限样式][up-policy-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 权限                                                    [全局 / 此项目] |
+----------------------------------------------------------------------------------+
| 审批（全局）                                                                     |
|   新任务开始时   [请求批准 / 跳过审批]                                           |
|   跳过审批时在规则区上方显示提醒                                                 |
+---------------------------------+------------------------------------------------+
| 允许命令                        | 屏蔽命令                                       |
| [模式] [+ 添加]                 | [模式] [+ 添加]                                |
| 现有允许规则列表                | 现有屏蔽规则列表                               |
+---------------------------------+------------------------------------------------+
| 窄窗口：允许命令和屏蔽命令改为上下排列                                           |
| 此项目：单列编辑本项目追加的屏蔽命令                                             |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。默认值当前是 `Ask for approval`。`TaskManager` 在收到 ACP 权限请求时读取此设置，跳过审批时从对端提供的选项中选择允许项。设置页重排应保留这一语义。未来的命令规则需要以宿主能收到并识别的权限请求为边界，界面应明确覆盖的范围。[OpenAir 持久化设置][oa-settings] · [任务管理器][oa-tasks]

### 3.5 规则与记忆

- **功能**。「规则与指令」汇总 `AGENTS.md`、`CLAUDE.md`、各智能体指令和按路径匹配的规则文件，显示来源、可读取它们的智能体及导入校验。可创建、重新扫描和在编辑器打开。「自动记忆」浏览已有笔记，按智能体设置支持的读写模式，可把选中的笔记提升到项目 `AGENTS.md`。Claude Code、Codex 和 Hermes 可用模式各有区别，设置的作用域取决于智能体。[规则与记忆页][up-memory] · [规则与记忆指南][up-memory-guide]
- **样式**。页头为「规则与指令 / 自动记忆」分段切换，列表按工作区、用户或智能体目录筛选。右栏区分路径、来源、解析告警和预览，路径及部分文件内容用等宽样式。自动记忆视图上方有每个智能体的模式控件，来源和信任状态以文字标识。[规则与记忆页][up-memory] · [规则与记忆样式][up-memory-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 规则与记忆                                              [全局 / 此项目] |
+----------------------------------------------------------------------------------+
| [规则与指令 / 自动记忆]                                                          |
| 切到自动记忆时：按智能体显示记忆模式                                             |
+---------------------------------+------------------------------------------------+
| [搜索] [+ 添加规则] [刷新]      | 当前条目标题                [在编辑器打开]     |
| [筛选来源]                      | 路径、来源、适用智能体                         |
|                                 |                                                |
| 工作区                          | 解析 / 信任提示                                |
|   AGENTS.md                     | 文件或记忆内容预览                             |
| 用户 / 智能体目录               |                                                |
|   指令文件 / 记忆笔记           | 选中可提升的笔记时：[提升到 AGENTS.md]         |
+---------------------------------+------------------------------------------------+
```

- **OpenAir 接入**。可以先做已知目录的只读发现、来源说明和通过 VFS 打开原生文件。创建规则、提升笔记和修改原生记忆设置应明确目标文件、写入范围和各 ACP 客户端实际支持的模式。[贡献指南][oa-guide] · [规则与记忆指南][up-memory-guide]

### 3.6 Swarm

- **功能**。设置本机及已存在的 SSH 主机可否运行 Swarm 成员、每台主机的并发上限、远程仓库路径和允许的智能体。远程主机支持检测已安装智能体。可按智能体为成员设置默认模型与思考强度。每个任务的分工及评审安排由协调任务决定。[Swarm 设置页][up-swarm] · [Swarm 指南][up-swarm-guide]
- **样式**。「机器」和「成员模型」两个主分组。机器条目顶部为机器名、句柄和状态，详情行展示并发数、路径选择和智能体复选框网格。成员模型区按智能体排列模型和思考强度控件。[Swarm 设置页][up-swarm] · [Swarm 样式][up-swarm-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > Swarm                                                   [全局 / 此项目] |
+----------------------------------------------------------------------------------+
| 机器                                                                             |
|   本机 / SSH 主机名    句柄、状态     [启用]                                     |
|     并发成员数 [数字输入]                                                        |
|     远程仓库路径 [输入] [选择目录]（SSH 主机）                                   |
|     [检查智能体]（SSH 主机）                                                     |
|     可运行的智能体  [ ] Claude Code  [ ] Codex  …                                |
+----------------------------------------------------------------------------------+
| 成员模型                                                                         |
|   Claude Code        [默认模型] [思考强度]                                       |
|   Codex              [默认模型] [思考强度]                                       |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。现有任务子智能体路由和 Git worktree 可作为相关基础。Swarm 还需要能独立启动并协调多个成员任务的后端、调度与远程执行机制，适合在本地会话功能稳定后独立设计。[任务管理器][oa-tasks] · [Worktree 管理器][oa-worktree] · [OpenAir 路线图][oa-roadmap]

### 3.7 技能

- **功能**。发现项目目录、用户目录、智能体原生目录和 Agent 插件中的 `SKILL.md`，支持搜索、来源筛选、重新扫描和安装。详情展示技能有效性、适用信息、来源和路径。运行模式可设为自动、仅斜杠或关闭，工作区可覆盖全局，模式变化即时保存且无需改动 `SKILL.md`。会话输入区另有当前任务的选择器。[技能页][up-skills] · [技能指南][up-skills-guide]
- **样式**。左栏顶部有搜索、安装、刷新和来源筛选。列表按来源分组，并在行上显示状态或警告。右栏顶部是标题和模式控件，下面分区呈现说明、路径、校验和元数据，含长路径及预览的区域独立滚动或省略。[技能页][up-skills] · [技能样式][up-skills-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 技能                                                    [全局 / 此项目] |
+---------------------------------+------------------------------------------------+
| [搜索技能] [+ 安装] [刷新]      | 技能名称                                       |
| [筛选来源]                      | [自动 / 仅斜杠 / 关闭]                         |
|                                 |                                                |
| 工作区 / 用户                   | 描述、来源和文件路径                           |
|   技能条目 · 状态               | 生效作用域和校验结果                           |
| 插件 / 智能体目录               | 技能元数据 / 内容预览                          |
|   技能条目 · 校验警告           |                                                |
+---------------------------------+------------------------------------------------+
| 页脚：技能运行模式即时生效                                                       |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。先确认扫描与显示范围，再验证三种 ACP 智能体能否接收或屏蔽这些技能。当前 ACP 已有可用命令入口，可用来展示对端上报的命令，插件自行发现的技能是否能被对端执行需要单独验证。[ACP 配置解析][oa-config-parser] · [会话视图][oa-session-view] · [技能指南][up-skills-guide]

### 3.8 MCP → 外部服务器

- **功能**。管理交给智能体连接的服务。支持全局和项目两层、同名项目配置覆盖全局、按智能体限制可用范围，以及从客户端原生配置中发现并导入。可通过表单或 `mcpServers` JSON 添加，也可浏览 MCP Registry。表单按传输方式填写命令、参数、环境变量，或 URL 和 HTTP 请求头。测试连接后可查看工具列表。页内变更即时保存，会话选择器可对当前任务覆盖启用状态。[外部 MCP 页][up-external] · [外部 MCP 指南][up-mcp-external-guide]
- **样式**。「已安装 / 注册表」分段页签下是可搜索的列表与详情。列表按全局、此项目、从智能体发现分组。选中服务器后，右侧提供范围、启用态、编辑、测试和工具列表。编辑弹窗在表单与 JSON 间切换，智能体范围用可选择的标签，测试状态和错误单独展示。[外部 MCP 页][up-external] · [MCP 样式][up-mcp-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > MCP > 外部服务器                                        [全局 / 此项目] |
+----------------------------------------------------------------------------------+
| [已安装 / 注册表]                                                                |
+---------------------------------+------------------------------------------------+
| [搜索服务器] [+ 添加] [更多]    | 服务器名称   所在作用域   [启用]               |
| [筛选来源]                      | 传输方式、连接参数、适用智能体                 |
|                                 |                                                |
| 全局 / 此项目                   | [编辑] [测试连接]                              |
|   服务器名称 · 地址或命令       | 连接状态 / 错误                                |
| 从智能体发现                    | 工具列表                                       |
|   服务器名称 · 来源             |                                                |
+---------------------------------+------------------------------------------------+
| 编辑弹窗：[表单 / JSON]   传输方式联动连接字段                                   |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。当前 `mcpServersJson` 已支持 JSON 编辑、手动格式校验和向 ACP 注入。可先加结构化列表、表单和 JSON 往返编辑，继续使用原解析行为。`AcpClient` 在新建和加载会话时按已协商的传输能力传入服务器，临时模型发现会话传空列表。「测试连接」需要独立的 MCP 客户端探测能力，配置变更提示应反映相应的生效时机。[OpenAir 持久化设置][oa-settings] · [OpenAir 设置页][oa-settings-ui] · [ACP 客户端][oa-acp]

### 3.9 MCP → IDE 服务器

- **功能**。把 IDE 自己的代码检索、语言服务、运行、调试等工具开放给智能体。页面有服务器开关、执行确认、连接状态、复制 Stdio / HTTP 客户端配置、监听地址、固定端口、保留或重置令牌、工具配置档和按项目特征过滤。还可管理运行工具窗口的完成与归档标签数量、可服务的后台项目和空闲卸载。底部可按工具类别或单项开关公开能力。[IDE MCP 设置定义][up-ide] · [IDE MCP 页面][up-ide-page] · [IDE MCP 指南][up-mcp-guide]
- **样式**。纵向布局。顶部为启用开关和连接信息，随后是工具暴露、连接、运行标签和后台项目。底部工具清单按类别分组，组标题显示已启用数量，类别和单项都有复选框，工具名称下提供简短说明。[IDE MCP 页面][up-ide-page] · [MCP 样式][up-mcp-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > MCP > IDE 服务器                                                        |
+----------------------------------------------------------------------------------+
| [ ] 启用 MCP 服务器    [ ] 无需确认即可运行工具                                  |
| 连接状态    [复制 Stdio 配置] [复制 HTTP 配置]                                   |
+----------------------------------------------------------------------------------+
| 工具暴露                                                                         |
|   工具配置档 [下拉]     [ ] 按项目特征隐藏工具                                   |
+----------------------------------------------------------------------------------+
| 连接                                                                             |
|   [监听地址]  [固定端口]  [保留令牌]                                             |
+----------------------------------------------------------------------------------+
| 智能体运行标签和后台项目                                                         |
|   [完成标签数量] [归档数量]                                                      |
|   [后台项目模式] [文件夹] [空闲卸载] [项目上限]                                  |
+----------------------------------------------------------------------------------+
| 公开的 IDE 工具                               [刷新工具]                         |
|   [ ] 工具类别（已启用 / 总数）                                                  |
|       [ ] 工具名称        工具说明                                               |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。外部 MCP 配置属于 ACP 客户端方向。开放 IDE 工具需要另行设计服务和工具调度。本仓库当前要求 JCEF 离线资源服务且禁止本地 HTTP/WebSocket 监听，因此 IDE 服务器页仅记录上游行为。需要评估可用的非监听式集成和 IntelliJ 平台工具访问边界后再定实现。[ACP 客户端][oa-acp] · [贡献指南][oa-guide]

### 3.10 Agent 插件

- **功能**。集中查看 Claude Code、Copilot、Codex、Gemini CLI 的原生插件包，按智能体和作用域启停或卸载。可管理市场，从各 CLI 支持的市场、仓库或本地目录安装。详情展示插件贡献的技能、MCP 等内容。安装及启用涉及原生清单与作用域，执行型 hook 和 MCP 进程有单独的确认。[插件页][up-plugins] · [插件指南][up-plugins-guide]
- **样式**。分「已安装 / 市场」，左侧支持搜索、智能体与状态筛选及分组选项。右侧展示名称、描述、版本、来源、启用开关和能力清单。需要批准的条目有警告状态，安装、市场管理及能力确认使用独立对话框。[插件页][up-plugins] · [插件样式][up-plugins-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > Agent 插件                                              [全局 / 此项目] |
+----------------------------------------------------------------------------------+
| [已安装 / 市场]（市场按智能体支持情况显示）                                      |
+---------------------------------+------------------------------------------------+
| [搜索] [+ 安装] [更多]          | 插件名称 · 版本             [启用]             |
| [筛选智能体] [筛选状态]         | 描述、来源、作用域                             |
|                                 |                                                |
| 按智能体分组                    | 插件贡献的能力                                 |
|   插件名称 · 启用状态           |   技能 / MCP 等资源                            |
|   插件名称 · 需要批准           |                                                |
|                                 | 需要批准时：[查看并批准能力]                   |
+---------------------------------+------------------------------------------------+
| 市场视图：选择市场和插件 → 预览 → 安装                                           |
| 独立对话框：管理市场、安装插件、确认能力                                         |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。每种 CLI 的原生插件格式和启停接口需要独立适配。可先确定有实际需求的驱动并做只读清单，再评估安装与信任流程。OpenAir 自身的 JetBrains 插件管理继续由 IDE 提供。[插件指南][up-plugins-guide] · [贡献指南][oa-guide]

### 3.11 自动化

- **功能**。配置本机调度器和远程守护进程的后台存活、应用关闭后的登录自启动、防止待机、错过计划时补跑一次或跳过，以及无改动工作树自动清理和保留脏工作树数量。顶部可查看活动计划和系统服务状态、一键暂停全部，或打开自动化面板管理具体任务。自动化面板负责运行历史和 Cron 等触发器，会话内的稍后发送和循环提示词从任务输入区发起。[自动化设置页][up-automations] · [自动化指南][up-auto-guide] · [默认设置][up-defaults]
- **样式**。页面开头是解释文字和调度器状态条，状态条放本地或远程标签、活动数量、服务状态及操作按钮，服务路径和报错显示在下方。主体分「后台与重启后运行」和「执行与工作树清理」，使用复选框、下拉框和数字输入。[自动化设置页][up-automations] · [自动化样式][up-automations-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 自动化                                                                  |
+----------------------------------------------------------------------------------+
| 调度器状态                                                                       |
|   本地 / 远程   活动计划数   系统登录服务状态                                    |
|   [暂停全部]（有活动计划时）    [打开自动化]                                     |
|   服务路径、报错或系统提示                                                       |
+----------------------------------------------------------------------------------+
| 后台与重启后运行                                                                 |
|   [ ] 关闭窗口后保持本地调度                                                     |
|   [ ] 断连后保持远程调度                                                         |
|   [ ] 应用退出后通过登录服务继续运行                                             |
|   防止系统待机 [下拉]                                                            |
+----------------------------------------------------------------------------------+
| 执行与工作树清理                                                                 |
|   错过计划时 [补跑一次 / 跳过]                                                   |
|   [ ] 自动删除无改动的临时工作树                                                 |
|   每项自动化保留的脏工作树 [数字输入]                                            |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。现有消息队列服务于活动任务，独立的定时调度还需要持久化运行记录、重启恢复和 worktree 清理契约。调度能力明确后，设置页才能反映真实的运行和暂停状态。[任务管理器][oa-tasks] · [Worktree 管理器][oa-worktree]

### 3.12 可观测性

- **功能**。本地记录任务、轮次和子智能体使用了哪些 MCP 服务、工具、技能、规则、记忆和插件。可启用本地索引，设置资源达到多少个已附加但未被调用的会话后提示未使用（默认 3，范围 `1–50`），以及填写可选的 OTLP/HTTP JSON traces 端点。端点为空时保留本地导出。按钮可进入工作区的智能体可观测性分析页。[可观测性设置页][up-observability] · [默认设置][up-defaults]
- **样式**。简短说明后是两个分组表单。本地索引与阈值为复选框和数字框，导出区为单行 URL 输入，底部是一个打开分析页的按钮。详细统计留在独立分析页。[可观测性设置页][up-observability] · [智能体通用页样式][up-agent-page-css]

```md
+----------------------------------------------------------------------------------+
| 智能体 > 可观测性                                                                |
+----------------------------------------------------------------------------------+
| 说明：按任务、轮次和子智能体记录资源使用情况                                     |
+----------------------------------------------------------------------------------+
| 本地记录与未使用资源分析                                                         |
|   [ ] 启用本地可观测性索引                                                       |
|   未使用提示阈值  [会话数]                                                       |
+----------------------------------------------------------------------------------+
| OpenTelemetry 导出                                                               |
|   OTLP traces 端点  [URL 输入]                                                   |
+----------------------------------------------------------------------------------+
| [打开智能体可观测性]                                                             |
+----------------------------------------------------------------------------------+
```

- **OpenAir 接入**。现有任务时间线和用量信息可作为本地分析的输入。需要先厘清 ACP 能标识哪些资源及其调用情况，然后再增加统计口径、存储与导出。记录可用资源和实际调用应区分，避免把没有上报的调用误算作零。[任务模型][oa-models] · [时间线归并][oa-timeline] · [任务存储][oa-store]

## 4. OpenAir 落地建议

### 界面与复用

- 保留 `Settings → Tools → OpenAir` 入口和稳定的 `com.openair.settings` ID。页面较少时可由原生 Swing 设置页承载，页面增长后评估在 IntelliJ 设置树中注册子页。全局导航、按钮和窗口层级沿用 CLion 设置体验，页面内部参考上游的分组和布局。现有设置入口为 `applicationConfigurable`。[OpenAir 设置页][oa-settings-ui] · [插件描述符][oa-plugin]
- 常规、权限这类页用 JetBrains 原生表单、分组分隔线和说明文字。编程智能体和外部 MCP 使用原生列表与详情分栏，长命令、路径和 URL 提供可复制的等宽预览。用 `JBUI` 管理缩放、用 IDE 主题的选中与焦点色处理交互状态。支持键盘选中条目、进入详情、从弹窗返回触发控件，并检查窄宽度和浅色、深色主题。[OpenAir 设置页][oa-settings-ui] · [贡献指南][oa-guide]
- 纯设置编辑继续服从 IntelliJ 的应用、重置和取消。连接测试、目录扫描和 CLI 检测等操作应在后台运行，结果回到对应的条目，页面销毁或切换条目后忽略已过期的结果。运行中任务的交互留在现有编辑器 Webview，若有配置状态跨桥，Kotlin、TypeScript 类型及浏览器模拟需同步。[OpenAir 设置页][oa-settings-ui] · [桥接协议][oa-bridge] · [Webview 类型][oa-web-types] · [Webview 客户端][oa-web-client] · [贡献指南][oa-guide]

### 配置与生效

| 需要明确的行为 | OpenAir 当前实况与接入要求 |
| --- | --- |
| 旧配置 | `openair.xml` 保存全局审批、空闲时间、智能体覆盖和外部 MCP JSON。拆页时可沿用现有数据模型。若增加结构化配置，优先读取现有字段并验证迁移往返，保留用户手写的 `providers.json` 合并行为。 |
| 启动与刷新 | 应用设置目前刷新 shell 环境和打开项目的提供者列表。需要显示通过覆盖合并后实际会执行的命令。涉及新进程启动参数的变更，标明其在后续启动时生效。 |
| 凭据 | 当前环境变量文本及 MCP JSON 位于应用设置状态。引入凭据管理时，API Key、敏感环境变量和请求头采用 IDE 凭据存储并通过引用关联。复制、导出、连接状态及错误消息应隐藏密钥值。 |
| 项目与会话范围 | 当前设置为应用级。增加作用域前，应定义全局、项目和会话的优先级、继承和清除含义，以及项目输入能配置哪些字段。可执行路径及命令应有明确的用户确认边界。 |
| 能力反馈 | ACP 传输、会话恢复、模型选项及权限请求由对端能力决定。界面应区分未检测、未安装、未登录、能力不可用和连接失败，并明确当前会话何时读取新配置。 |

本表的当前行为来自设置持久化、启动配置合并、ACP 会话构造和任务管理实现。[OpenAir 持久化设置][oa-settings] · [OpenAir 设置页][oa-settings-ui] · [ProviderRegistry][oa-provider] · [ACP 客户端][oa-acp] · [任务管理器][oa-tasks]

### 可分批实施的范围

1. **整理已有设置入口**。把空闲释放归到常规、默认审批归到权限、3 个 ACP CLI 归到编程智能体、JSON 编辑归到 MCP 外部服务器。沿用已有设置和持久化，验证旧配置能读写、重置能恢复、取消不会保存。
2. **补齐可直接接到现有 ACP 的编辑与反馈**。编程智能体列表增加状态、有效启动参数预览和刷新，外部 MCP 增加结构化表单、逐条校验及 JSON 切换。验收覆盖三种智能体、含引号和空格的参数、无效 JSON、stdio/HTTP 能力过滤和无提示模型发现。
3. **为需要新能力的页面逐项确认后端契约**。模型提供商先确认三种客户端的兼容方式。规则与记忆、技能和 Agent 插件先确认支持的原生文件与作用域。Swarm、自动化、可观测性和 IDE 工具服务各自定义对应的任务、权限、数据和运行生命周期。当前项目分期见原路线图。[OpenAir 路线图][oa-roadmap]

[up-pages]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/settingsPages.ts
[up-tree]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/model/pages.ts
[up-zh]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/platform/locales/text/zh.json
[up-dialog]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/dialog/SettingsDialog.tsx
[up-dialog-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/dialog/SettingsDialog.module.css
[up-form]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/components/Form.tsx
[up-form-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/components/Form.module.css
[up-master]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentMasterDetail.tsx#L61
[up-master-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentMasterDetail.module.css
[up-agent-page-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SettingsPage.module.css
[up-general]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/pages/tools.tsx#L1058-L1274
[up-defaults]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/platform/agentSettings.ts
[up-providers]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ModelServicesPage.tsx
[up-providers-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ModelServicesPage.module.css
[up-agents]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentList.tsx
[up-agents-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentList.module.css
[up-policy]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPolicyPage.tsx
[up-policy-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPolicy.module.css
[up-memory]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/MemoryPage.tsx
[up-memory-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/MemoryPage.module.css
[up-swarm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmSettingsPage.tsx
[up-swarm-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmSettings.module.css
[up-skills]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SkillsPage.tsx
[up-skills-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SkillsPage.module.css
[up-external]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/McpServersPage.tsx#L348
[up-ide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/pages/mcpServer.tsx#L296
[up-ide-page]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/McpServersPage.tsx#L284
[up-mcp-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/McpServers.module.css
[up-plugins]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPluginsPage.tsx
[up-plugins-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPluginsPage.module.css
[up-automations]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AutomationsSettingsPage.tsx
[up-automations-css]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/Automations.module.css
[up-observability]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ObservabilitySettingsPage.tsx
[up-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx
[up-agents-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L162-L193
[up-providers-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L171-L185
[up-mcp-external-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L211-L218
[up-skills-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L220-L226
[up-memory-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L228-L234
[up-plugins-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L236-L245
[up-swarm-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L299-L349
[up-auto-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L351-L360
[up-mcp-guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/mcp.mdx
[oa-guide]: ../AGENTS.md
[oa-roadmap]: design-and-roadmap.md
[oa-settings-ui]: ../src/main/kotlin/com/openair/ide/settings/OpenAirSettingsConfigurable.kt
[oa-settings]: ../src/main/kotlin/com/openair/settings/OpenAirSettings.kt
[oa-provider]: ../src/main/kotlin/com/openair/acp/ProviderRegistry.kt
[oa-config-parser]: ../src/main/kotlin/com/openair/acp/AcpConfigParser.kt
[oa-discovery]: ../src/main/kotlin/com/openair/acp/ModelDiscoveryService.kt
[oa-acp]: ../src/main/kotlin/com/openair/acp/AcpClient.kt
[oa-tasks]: ../src/main/kotlin/com/openair/session/TaskManager.kt
[oa-models]: ../src/main/kotlin/com/openair/session/Models.kt
[oa-timeline]: ../src/main/kotlin/com/openair/session/TimelineReducer.kt
[oa-store]: ../src/main/kotlin/com/openair/session/TaskStore.kt
[oa-worktree]: ../src/main/kotlin/com/openair/vcs/WorktreeManager.kt
[oa-plugin]: ../src/main/resources/META-INF/plugin.xml
[oa-bridge]: ../src/main/kotlin/com/openair/ide/bridge/BridgeProtocol.kt
[oa-web-types]: ../webview/src/bridge/types.ts
[oa-web-client]: ../webview/src/bridge/client.ts
[oa-composer]: ../webview/src/components/ComposerInput.tsx
[oa-session-view]: ../webview/src/views/SessionView.tsx
