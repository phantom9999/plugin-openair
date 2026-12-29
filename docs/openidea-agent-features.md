# OpenIDEA 智能体功能分析

分析基线为 OpenIDEA `main` 的 [`99fed33`（v0.1.64）][revision]。本文根据该提交的中文指南、前后端源码和测试用例整理。在线模型、账户登录以及各平台客户端的实际运行表现未做验证。

另见[智能体实现调研](openidea-agent-implementation-overview.md)，其中记录了 OpenIDEA `4a2d2164` 版本的实现细节。

OpenIDEA 把外部编码智能体接入 IDE。每个任务有独立的会话、工作目录、执行状态和改动记录，可继续交互、审查代码和处理审批。CLI 及其服务商提供模型与账号，OpenIDEA 管理安装与接入、对话、IDE 工具、协作和调度。服务商的订阅、用量和 API 费用仍按原有渠道计算。 [智能体指南][agents]

| 使用场景 | 功能入口 | 执行方式 |
| --- | --- | --- |
| 修复缺陷、实现功能、解释代码 | 新建智能体任务 | 单个智能体在当前目录或 Git worktree 中执行 |
| 比较多个实现 | Compare Models | 多个独立会话分别完成同一份提示词 |
| 拆分较大的任务 | Swarm 或 `/swarm` | 协调者分派不同工作，跟踪进度并组织集成 |
| 定时或重复检查 | 自动化、`/loop`、`/after` | 在指定时间触发新任务或向现有会话发送提示词 |

## 1. 智能体接入与模型配置

### 内置驱动与兼容性

| 类型 | 该提交中的接入项 |
| --- | --- |
| 原生驱动 | Claude Code（`stream-json`）、Codex（`codex app-server`）、GitHub Copilot（`copilot --headless --no-auto-update --stdio`） |
| 预定义 ACP | Gemini CLI、Cursor、OpenCode、Qwen Code、Qoder、Qoder CN、CodeBuddy Code、Kimi CLI、TRAE CLI、Goose、Auggie、Kiro、Mistral Vibe、Hermes Agent、Google Antigravity、Jcode、OMP、DeepSeek Harness |
| 兼容条目 | `claude-acp`、`codex-acp` 仍可供已有任务或自定义配置使用，原始条目默认隐藏 |

该提交的中文指南把 Copilot 列为 `copilot --acp`，并少列了 OMP 和 DeepSeek Harness。源码中 Copilot 默认走原生驱动，在特定 headless 协议兼容问题下回退到 `copilot --acp`。安装来源也会影响实际使用的驱动和可执行文件。 [内置及兼容驱动][providers] · [Copilot 回退][copilot-fallback]

- **安装与登录。** 「设置 → 智能体 → 编程智能体」显示 CLI 是否可用，并可为支持的 CLI 安装、检查更新、登录或移除 IDE 托管副本。安装可发生在本机、SSH 主机、WSL 或开发容器所在的项目主机。使用 npm 安装的 CLI 需要该主机有 Node.js 和 npm。登录时如果 CLI 提供设备码，IDE 可以显示、复制并打开浏览器。Copilot 可使用 CLI 自己的账号，也能选择通过 GitHub CLI 登录的账号。
- **扩展接入。** ACP Registry 支持搜索、安装、更新和移除。注册表提供校验值时会验证下载内容。通过 `agents/<id>.toml` 可以添加 stdio ACP 智能体或覆盖内置启动配置，指定程序、参数、环境变量、图标等。支持的内置智能体可复制为独立实例，分别保存配置目录、账号、默认模型和任务记录。
- **选择模型和执行选项。** 新任务可选择模型、执行模式、审批方式，以及 CLI 提供的思考强度、上下文大小等选项。Claude Code 的部分会话还提供 Ultracode。设置按项目保存。模型目录支持缓存、后台和手动刷新，查询目录不发送提示词。Claude Code 和 Codex 可使用手工输入的模型 ID。
- **在会话中换模型。** 能直接切换的驱动会应用新设置。需要恢复会话才能切换的驱动会在发送下一条消息前恢复并应用新模型及强度。恢复或设置失败时，IDE 会还原选择并保留待发送消息。 [安装与登录][cli-management] · [自定义配置][custom-agents] · [选模型与切换][model-selection]

### 连接自定义模型提供商

在「设置 → 智能体 → 模型提供商」配置 API 地址、凭据和模型后，可将协议兼容的模型关联到编码 CLI。新会话优先使用关联的提供商配置，任务里明确指定的模型可覆盖默认模型。

| 智能体 | 可关联的协议 |
| --- | --- |
| Claude Code | Anthropic Messages，可用 API Key 或 Bearer。支持将 Opus、Sonnet 和 Haiku 分别映射到同一提供商的不同模型。 |
| Codex | OpenAI Responses |
| Gemini CLI | Gemini |
| Qwen Code | OpenAI Chat Completions |
| OpenCode | OpenAI Chat Completions、OpenAI Responses 或使用 API Key 的 Anthropic Messages |

可使用 New API 等预设，也可手填网关地址和模型 ID。测试连接只获取模型列表，测试模型在用户确认后才发送一条短提示词。 [提供商配置][cli-management] · [协议匹配源码][model-protocols]

## 2. 新建、使用和管理任务

### 新建任务与选择执行目录

- 右侧「智能体」工具窗口可新建任务。快捷键为 macOS 的 `⇧⌘I`，Windows/Linux 的 `Ctrl+Alt+Shift+I`。对话可显示在编辑器标签页或工具窗口。
- 输入 `@` 引用文件，输入 `/` 使用命令。编辑器选区和项目树文件可以通过「发送给 Agent」加入草稿，也支持粘贴、拖放和附加文件或图片。对支持内嵌附件的驱动，32 KB 以内的引用文本可直接送入提示词，较大或二进制附件可通过带类型和大小的资源链接传递。
- 「发送给 Agent」也可把类似 `@src/app.ts#L10-25` 的引用填入支持的终端 CLI 输入框。发送动作由用户触发。终端任务在 SSH、tmux 等隐藏进程的场景下可能无法被识别。
- 选择**当前工作区**时，智能体直接修改当前检出目录。选择**新 worktree**时，从指定基础分支创建独立工作树与 `agent/<任务>` 分支，一般位于项目旁的 `<项目名>.worktrees`。要求 Git 仓库至少有一次提交。界面也可选取可复用的已有工作树。 [新建与上下文][model-selection] · [编辑器引用][editor-context] · [工作树选择器][worktree-picker]

### 对话和干预

| 操作 | 具体表现 |
| --- | --- |
| 查看过程 | 会话展示回复、CLI 上报的思考和进度、计划、命令输出、工具调用、审批、结构化提问及子智能体。可搜索对话、按轮次跳转，回复支持 Markdown 和 Mermaid。Claude Code 支持查看其后台命令的持续输出。 |
| 排队与即时引导 | 忙碌时提交的消息可排队、编辑或移除。Claude Code、Codex、GitHub Copilot 和声明相应能力的 ACP 驱动可收到当前轮内的即时引导。其他驱动的「立即发送」会先停止当前轮再发送。 |
| 审批与提问 | 直接在任务中处理允许、拒绝、停止等请求，或回答智能体发来的结构化问题。 |
| 修改历史与分叉 | 有相应能力和检查点时，可编辑历史消息重新执行、回滚到某条消息并恢复后续文件改动、引用消息、重新生成回复，或从某条回复分出新任务。 |
| 更换接手智能体 | 让另一款已安装的智能体在同一目录接手下一条消息。它收到长度受限的原始任务、近期对话、工具名称和状态。需要的文件和图片应重新附上。 |
| 优化提示词 | 使用当前选定的智能体与模型改写草稿。支持取消和撤销，保留附件。适用于本地、单智能体、具有只读模式的任务，会消耗该智能体的用量。 |

输入区支持聚焦快捷键以及在支持的模型上循环调节思考强度。Claude Code 还可能给出下一条提示词建议。 [会话交互][session-guide] · [结构化提问用例][question-test] · [轮次导航用例][turn-outline-test] · [回滚条件][rewind]

### 任务组织、恢复与产物

- 侧栏展示等待输入、失败、达到用量上限、运行中、待审阅、已归档等状态，支持未读或待输入角标。可搜索、排序、置顶、自建分组、重命名、归档、复制为新任务，也可在任务的目录里打开终端。
- 对话可按项目保存并跨重启恢复。可恢复的 CLI 进程默认空闲五分钟后释放，下次发送时再启动。中断任务可单独或批量恢复，部分暂时性网络故障会显示等待网络或重试状态。
- 可以按当前项目、当前 Git 仓库及其各工作树，或本机全部项目找到支持的外部 CLI 会话。导入后沿用原执行目录。
- 单个任务可以复制会话 ID，也可将提示词、回复和支持的工具记录导出为 Markdown。会话还会聚合已识别的 PR、Issue、引用和文件产物，方便回查。 [工具窗口与会话导入][task-window] · [导出和恢复操作][task-actions] · [网络恢复用例][recovery-test] · [会话产物用例][asset-test]

## 3. 代码改动与审阅

| 能力 | 具体表现 |
| --- | --- |
| 查看 diff | 「显示更改」可以切换整个任务和最近一轮。整个任务以创建时的内容为基线，包含当时未提交的文件状态。最近一轮以该轮开始时为基线。适用的 Subversion 工作副本也支持查看和回滚。 |
| 在 diff 上反馈 | 可在差异行添加、编辑和移除评论，把多条评论批量送回当前任务的输入框。 |
| 编辑器内审阅 | 可在本地 Git 项目对适用任务开启。IDE 高亮已落盘的改动，显示删除的行和词级变化，提供逐块、逐文件或批量的保留和撤销。待审记录可跨轮次、任务和重启保留。 |
| 接收 worktree 改动 | 将所选文件或整组改动复制到自己的检出目录，也可走 Git 合并或 cherry-pick。接收时，遇到自己另行修改的文件，IDE 可报告跳过的项。 |
| 回滚与限制 | 支持文件级、整轮或任务级的适用回滚。检查点过期或安全基线缺失时可用操作会受限。例如，如果任务开始前未保留一个超过 8 MB 的文件版本，文件仍可列出，行数和对应 diff 可能缺失。 |

编辑器内的「保留」确认已经写入当前目录的内容。worktree 的「接收」实际复制另一份工作树中的内容。前者的撤销会检查是否有智能体仍在写同一检出，以及文件的当前版本、编码和换行是否允许安全恢复。 [更改与编辑器审阅][changes-guide] · [差异行评论用例][diff-comment-test] · [接收变更实现][accept-changes]

## 4. 并行模型对比

新任务页面的 **Compare Models…** 可以运行至少两个、最多八个尝试。每个尝试可以选不同的 CLI、模型和配置，也可重复同一个模型。任务都收到同一份提示词。选择 worktree 时，各尝试在从同一个基础提交创建的独立工作树里执行。

- **对比界面。** 并排看实时会话、执行状态、耗时和已上报 token。可检查不同尝试改了哪些文件，对比两个尝试对同一文件的差异，也可向一个或多个尝试发送后续消息。
- **AI Judge。** 可指定评审模型。它根据原始需求、各尝试回复、工具及验证记录和 diff，输出结构化评分卡、推荐方案与理由，并区分测试、构建和 Lint 的通过、失败与未运行。使用者在查看证据后决定接收哪个结果。
- **挑选成果。** 可以接收一个方案、切换到另一个、撤销已接收改动，并清理未选尝试及相应工作树。 [并行对比入口][compare-home] · [批次及基础提交][compare-backend] · [对比界面][compare-editor] · [评审评分卡][judge]

## 5. Swarm 多智能体协作

在本地项目新任务页点 **Swarm** 或输入 `/swarm`，任务即以协调者身份启动。协调者阅读项目、拆解目标、写分工、创建成员并检查汇报。用户可以用提及指定某项工作应由哪个智能体、模型或机器负责。成员可以再创建向它汇报的助手。

- **分工、审查和集成。** 成员各有独立会话，涉及代码的成员通常有自己的 Git 工作树，提交后交由审查成员检查。协调者再分派集成和最终验证。成员可分别使用不同模型和 CLI。
- **团队跟踪。** 总览呈现工作线、任务、成员与状态。消息板记录派工、汇报和决定，支持搜索、发送者或接收者筛选以及消息编号跳转。关系图和蜂巢图可回放进度、提及和等待关系。用户可以打开任一成员会话，处理权限和提问。
- **调度和停止。** 成员通常在收到提及时继续工作，协调者可根据未读消息或待办重新唤醒。一个 Swarm 最多同时运行八个成员，每台机器默认四个，满额后成员等空位。可全部停止、继续或移除成员。移除后的任务和分支可以继续查看。每个运行成员分别占用所选 CLI 的用量。
- **跨 SSH 主机。** 配置主机后可探测已安装的 CLI、限定允许使用的智能体，并设置并发数。代码任务的分支通过 Git 同步到远端，提交回传协调者所在机器，未提交文件留在执行主机。可迁移成员，从最后同步的提交和交接上下文继续。
- **协作工具。** 通过专用连接提供 `swarm`、`post_message`、`read_board`。关闭 IDE MCP 服务器仍可协作。远端成员不会自动继承本机上的其他 MCP、技能或记忆文件。

Compare Models 的每个尝试解决同一问题，Swarm 的成员承担不同工作。CLI 原生子智能体则由所选 CLI 在当前任务内部发起，其可见状态与控制取决于驱动上报的能力。 [Swarm 分工和调度][swarm] · [远程成员及迁移][swarm-ssh] · [本地入口条件][compare-home]

## 6. 自动化和定时任务

**会话内调度**通过输入框时钟按钮、`/after 1h …` 或 `/loop 10m …`，向当前对话稍后或定期发送消息。**持久化自动化**可从工具窗口、设置或 `/automate` 进入。提示词可以在对话框编辑、预览，也可在单独的 Markdown 标签页编写，保存后才应用到计划。 [自动化界面与入口][automation-guide]

| 配置项 | 支持范围 |
| --- | --- |
| 触发器 | 每小时、每天、工作日、每周、带 IANA 时区的五字段 Cron、单次执行、仅手动。支持预览后续时间。 |
| 工作区 | 当前检出、独立 Git worktree 或仅聊天。没有改动的临时工作树可自动清理，同时保留会话记录。 |
| 会话延续 | 每次创建新会话，或复用一个滚动会话。 |
| 审批 | 编辑和命令都询问，自动接受编辑但命令仍询问，或在全局审批限制内自动批准。需要输入的运行会进入对应状态。 |
| 补跑与停止 | 错过运行可在唤醒后补跑一次、跳过或继承全局策略。可设置最多运行次数和停用日期。 |
| 日常管理 | 暂停、恢复、立即运行、复制、查看运行历史和触发来源，导入或导出带 YAML 头部的 `.automation.md`。导入的计划默认暂停。 |
| 后台运行 | 桌面应用或远程 `openidea-server --daemon` 可以运行计划。也可以启用 `--scheduler` 登录服务，让计划在关闭 IDE 后继续运行。 |

允许智能体自行续排时，正在执行的计划可通过 `schedule_next_run` 写入一次性的下次运行时间和可选提示词。最短延迟 60 秒，仍受次数和停用日期限制。其他 MCP 计划写入操作需要在可信窗口中人工确认，无人值守任务不能用这些管理操作新建、修改或触发自动化。 [自动化数据模型][automation-model] · [补跑与停用界面][automation-options] · [MCP 调度限制][automation-mcp]

## 7. IDE MCP 工具及权限

通过「设置 → 智能体 → MCP → IDE 服务器」启用后，支持的智能体可使用 `openidea` MCP。外部客户端也可通过 stdio 或 HTTP 接入。服务器默认关闭，启用后默认仅监听本机，HTTP 请求需要访问令牌。可在设置里按组或逐项控制暴露的工具。 [启用与连接][mcp-connect] · [IDE MCP 工具列表][mcp-tools]

| 能力 | 实际动作 |
| --- | --- |
| 项目、文件与编辑器 | 获取工作区根目录、列目录、读文件和部分依赖源码、搜索文本与正则、读取编辑器和打开文件、创建文件、应用补丁。 |
| 代码理解与重构 | 通过索引和语言服务器搜索符号、查引用和实现、查看调用层次及类型层次、获得符号说明、重命名、格式化和优化 import。 |
| 诊断与运行 | 读取项目或文件诊断，通过 `check_files` 触发修改后的重新分析，执行 IDE 运行配置或构建。 |
| 命令和进程 | 在 Run 窗口启动命令、读取实时输出、等待指定就绪信号、输入数据、停止进程。用户对同一标签页的干预可以被反馈到智能体。 |
| 调试 | 启动受支持的调试会话、读取控制台、管理断点、暂停和继续、查看调用栈与变量，执行适用的表达式求值或变量修改。 |
| Git | 获取仓库、状态和磁盘上的 diff，以及设置 Git 日志过滤。 |
| 开发容器 | 查看本地开发容器状态和日志，执行适用的启动、重建、停止与容器内命令操作。 |
| HTTP 客户端 | 枚举项目中的 HTTP 请求，根据确认和脚本规则执行单条请求。 |
| 数据库 | 查数据源、模式、对象和结构描述。部分数据库驱动支持经确认执行单条只读 SQL，由 IDE 连接执行。 |
| 自动化与插件 | 列出、预览和管理自动化，打开插件视图，调用通过插件注册的其他 MCP 工具。 |

实际操作可以从查符号引用开始，经由语言服务器完成重命名，然后重新分析文件，最后运行项目已经配置好的测试。依赖编辑窗口或调试界面的工具需要项目窗口。IDE MCP 可按设置访问批准范围内的后台项目。远程窗口的 MCP 服务器由 `openidea-server` 在项目主机上提供。 [工具行为][mcp-tools] · [命令与容器][mcp-execution] · [后台项目与远程][mcp-background]

## 8. 外部 MCP、技能、规则、记忆和插件

| 能力 | 管理方式与生效范围 |
| --- | --- |
| 外部 MCP | 添加项目级或用户级服务器，兼容的客户端支持 stdio、HTTP 或 SSE。可按表单配置或粘贴 JSON，从其他工具的配置发现并导入，连接测试时查看工具列表，也可浏览 MCP Registry。工作区同名条目覆盖用户条目，外部写入的工作区条目需要批准，可在输入框用 `/mcp` 覆盖当前会话。 |
| 技能 | 集中查看从项目、用户及各 CLI 文件夹发现的 `SKILL.md`，展示真实路径、校验结果和来源。可按用户、工作区或任务选择自动、仅斜杠调用或关闭。通过 `/skills` 处理会话选项。可从 GitHub 或 `skills.sh` 链接预览、检查并安装技能。 |
| 规则与指令 | 汇总 `AGENTS.md`、`CLAUDE.md`、Copilot 和 Gemini 指令文件，以及按路径生效的规则。显示原生加载这些规则的智能体，可创建和打开文件，查看过长规则或失效导入等提示。 |
| 跨会话记忆 | Claude Code 支持默认、开启和关闭。Codex 额外支持只读和单会话覆盖。Hermes 支持开关。可把选定的记忆笔记提升到 `AGENTS.md`，供其他读取该文件的智能体使用。 |
| CLI 原生插件 | 支持 Claude Code、Copilot、Codex 和 Gemini CLI 的原生插件或扩展。可按受支持的作用域安装、启停，查看插件贡献的技能、MCP 和记忆来源。安装预览锁定来源版本，对可执行 MCP 进程和 hook 内容单独确认。 |
| OpenIDEA WASM 插件 | IDE 插件通过自己的清单向宿主贡献技能和 MCP 工具。模型从 MCP 获取工具描述、参数定义和执行结果，工具代码在插件宿主里按授权运行。 |

同一个任务可以同时使用项目规则、技能和工具。例如，规则规定测试要求，技能描述排查顺序，IDE MCP 负责执行代码检查。CLI 的工具声明和调用结果会消耗模型上下文，技能正文通常按需读取，具体加载方式由驱动决定。 [资源设置][resources-settings] · [资源生命周期][resources] · [技能安装源码][skill-installer] · [MCP Registry 界面][mcp-registry] · [外部 MCP 协议][mcp-transports]

## 9. 权限、用量与跨端执行

- **项目信任与命令审批。** OpenIDEA 需要项目受信任才能启动编码任务，Codex 还可能要求单独批准加载项目的 `.codex` 配置。支持的代理可给出单次允许、会话允许、始终允许或拒绝等选项。项目只能追加禁止命令，允许命令及新任务默认审批由用户级设置控制。该版本中，支持的 CLI 完成过初次任务后，新任务默认可能使用绕过审批的模式，这时 OpenIDEA 的命令规则会跳过。可在「设置 → 智能体 → 权限」选择新任务开始时请求批准。Codex 的 Auto review 仍使用工作区沙箱，超出范围的操作交给 Codex 审查智能体决定。 [项目信任][project-trust] · [任务权限][session-guide] · [命令规则][permission-settings]
- **当前会话用量。** 输入框的上下文圆环显示上下文窗口占用。「会话信息」展示支持的 CLI 提供的限额、重置时间、费用等数据。远程会话的用量以执行主机可用的信息为准。Claude Code 也可显示本机或远端项目上的原生 `statusLine`。 [会话用量与状态行][usage-guide]
- **可观测性。** 会话检查器可按会话、轮次或子智能体看 Trace、MCP、工具、技能、规则记忆和插件使用。工作区层面可跨任务和自动化汇总，找出高频工具及多次附加但始终未调用的资源。数据可建立本地索引，支持复制 OpenTelemetry Trace JSON 或配置 OTLP 收集地址。 [会话范围选择][usage-inspector] · [可观测性设置][observability]
- **远程与手机。** SSH、WSL 和开发容器项目的 CLI 在各自项目主机上运行。手机通过已配对电脑或支持的后端连接查看和续聊，可用 Git 工作树创建任务，也可处理等待输入的审批。审批界面提供任务、执行主机、分支和目录，并在回复前校验请求是否仍有效。 [远程 IDE MCP][mcp-background] · [连接移动端及处理审批][mobile]
- **提交消息。** 可按 Git 提交窗口纳入的变更生成提交消息，默认使用最近任务的智能体。也可选择其他 CLI，或由所配置的模型提供商直接生成。 [版本控制集成][commit-message]

[revision]: https://github.com/l0ng-ai/openidea/commit/99fed337097be4a73edf4b25b7280c8b8c3fc14c
[agents]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx
[providers]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/provider.rs#L101-L151
[copilot-fallback]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/lib.rs#L11457-L11483
[cli-management]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L162-L193
[custom-agents]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L251-L297
[model-selection]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L42-L100
[model-protocols]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/agentProtocols.ts#L3-L44
[editor-context]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L143-L148
[worktree-picker]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/HomeEditor.tsx#L689-L779
[session-guide]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L82-L118
[question-test]: https://github.com/l0ng-ai/openidea/blob/99fed33/e2e/agentQuestions.spec.ts#L50
[turn-outline-test]: https://github.com/l0ng-ai/openidea/blob/99fed33/e2e/agentTurnOutline.spec.ts#L65-L110
[rewind]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/session/messages.tsx#L516-L579
[task-window]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L150-L160
[task-actions]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/taskActions.ts#L487-L599
[recovery-test]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/recovery.test.tsx#L423-L530
[asset-test]: https://github.com/l0ng-ai/openidea/blob/99fed33/e2e/agentSessionAssets.spec.ts#L68
[changes-guide]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L120-L141
[diff-comment-test]: https://github.com/l0ng-ai/openidea/blob/99fed33/e2e/agentDiffReviewComments.spec.ts#L5
[accept-changes]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/session/ChangesTab.tsx#L504-L551
[compare-home]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/HomeEditor.tsx#L317-L396
[compare-backend]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/lib.rs#L3645-L3698
[compare-editor]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/ParallelComparisonEditor.tsx
[judge]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/lib.rs#L15289-L15336
[swarm]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L299-L330
[swarm-ssh]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L332-L349
[automation-guide]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L351-L360
[automation-model]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/automation.rs#L32-L114
[automation-options]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/AutomationDialog.tsx#L1213-L1249
[automation-mcp]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-host/src/mcp/automations.rs#L935-L962
[mcp-connect]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/mcp.mdx#L10-L31
[mcp-tools]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/mcp.mdx#L85-L135
[mcp-execution]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/mcp.mdx#L137-L170
[mcp-background]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/mcp.mdx#L172-L226
[resources-settings]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L211-L245
[resources]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agent-resources.mdx#L8-L18
[skill-installer]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/skill_installer.rs#L1-L16
[mcp-registry]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/McpRegistryBrowse.tsx#L1-L35
[mcp-transports]: https://github.com/l0ng-ai/openidea/blob/99fed33/crates/ide-agent/src/mcp.rs#L177-L235
[project-trust]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L36-L40
[permission-settings]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/AgentPolicyPage.tsx#L21-L105
[usage-guide]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/agents.mdx#L195-L209
[usage-inspector]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/SessionUsageInspector.tsx#L247-L280
[observability]: https://github.com/l0ng-ai/openidea/blob/99fed33/src/features/agents/ObservabilitySettingsPage.tsx#L13-L58
[mobile]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/remote/mobile.mdx#L51-L65
[commit-message]: https://github.com/l0ng-ai/openidea/blob/99fed33/docs/zh/guide/vcs.mdx#L57-L66
