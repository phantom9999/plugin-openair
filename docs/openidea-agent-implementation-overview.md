# OpenIDEA「智能体」功能与实现调研

本文沿用[设置页调研](openidea-agent-settings.md)的 OpenIDEA 快照 `4a2d2164fb300cf03887681357ce5b5ee038f727`，追踪从新建任务、会话交互到代码审查的实现，并记录并行对比、Swarm、自动化和可观测性。功能依据该版本的前端、Rust 后端、官方指南及相关测试核对，未启动 OpenIDEA 或各家 CLI 实测。CLI 的启动方式与能力判断以固定提交的源码为准。[智能体指南][guide] · [功能注册][activation] · [宿主接口][ops] · [内置驱动][providers]

## 1. 从界面能做什么

| 功能 | 用户操作与结果 | 主要实现入口 |
| --- | --- | --- |
| 任务管理 | 在右侧工具窗口新建、搜索和打开任务。可置顶、自建分组、拖放、重命名、复制为新任务、归档和导入。可切换在编辑器标签页或工具窗口聊天。状态区分等待输入、失败、额度受限、运行、待审阅和归档，角标汇总待处理任务。 | [AgentsView][sidebar] · [任务菜单][actions] · [工具窗口指南][guide-sidebar] |
| 选择执行环境 | 在新任务页选项目、智能体、模型、模式和思考强度等选项，在当前工作区、新 Git worktree 或可复用 worktree 中运行。 | [HomeEditor][home] · [startTask][start-task] |
| 输入上下文 | `@` 引用文件或选区，`/` 选择可用命令，可粘贴、拖放或附加文件。编辑器和项目视图支持「发送给 Agent」，也可把引用送进支持的终端 CLI 输入框。 | [Composer][composer] · [终端目标路由][terminal] · [上下文指南][guide-context] |
| 会话交互 | 流式显示回复、思考、计划、工具输出及子智能体。支持对话查找、按回合定位、排队、编辑队列、立即引导、立即发送和停止。等待确认时显示权限或结构化问题卡。 | [SessionEditor][session] · [Stream][stream] · [SessionComposer][session-composer] |
| 多轮操作 | 引用和复制 Markdown、重新生成、编辑旧消息、按轮回滚、从历史点分叉、导出对话。还可指定下一条消息由另一个智能体接手。 | [会话状态库][store] · [导出实现][export] · [接手实现][handoff] |
| 进程与历史恢复 | 对可恢复任务释放空闲进程、继续被打断的任务，并导入 CLI 中已存在的会话。外部导入可浏览此项目、此仓库或各项目的历史。 | [会话恢复与导入指南][guide-sidebar] · [历史发现][external] · [任务引擎][engine] |
| 代码改动 | 从会话标题栏查看整个任务、最近一轮和历史记录的改动。可逐文件看 diff、回滚、接收 worktree 改动，或在 diff 行上写评审意见并发回会话。符合条件的本地任务还能在普通编辑器中逐处保留或撤销。 | [ChangesTab][changes-ui] · [行内评论][diff-review] · [编辑器审查指南][guide-review] |
| 多方案对比 | 同一提示词跑多个模型或智能体，并排比较回复、改动、时间和用量，选择结果或启动评审智能体给出评分。 | [比较任务编辑器][comparison] · [批量创建与评审接口][command-create] |
| Swarm | 在一个任务中由协调者组织多个协作成员，查看成员、工作进展、关系图和消息板，可在支持的 SSH 主机上运行成员。 | [Swarm 界面][swarm-ui] · [协作引擎][swarm] |
| 自动化 | 在工具窗口管理计划和运行记录。在会话中可稍后发送或循环发送，也可为项目建立定时提示词任务。 | [自动化编辑器][automation-ui] · [调度器][scheduler] |
| 模型和资源管理 | 安装、登录、设置编程智能体和模型服务。分别管理 MCP、技能、规则、记忆和 CLI 插件，并在会话内选择支持的资源。 | [设置调研](openidea-agent-settings.md) · [新任务请求][start-task] |
| 用量与可观测性 | 会话中显示上下文、额度、费用和适用的 Claude Code 状态行。分析页可查看整个任务或某一轮使用的工具和资源，也可跨任务分析。 | [会话编辑器][session] · [工作区分析页][observability-ui] · [统计实现][observability] |

### 1.1 桌面工作区与操作入口

工具窗口、编辑器和改动面板通过任务 ID 关联。下图标出常用入口的位置，控件可随任务能力、工作目录和焦点变化。[功能注册][activation] · [工具窗口][sidebar] · [新任务页][home] · [会话标题栏][session-header] · [会话输入区][session-composer]

```md
右侧工具窗口                编辑区
  新建任务 ──────────────> 新任务页
  搜索任务                   提示词输入、@ 文件、/ 命令、附件
  置顶 / 自定义组            智能体、模型、模式、思考强度
  按状态分组                 项目、工作区 / worktree、分支、发送
  选中任务 ──────────────> 会话页（也可以在工具窗口显示）
  更多菜单                   页头：智能体、分支、终端、用量、显示更改
    导入会话                 正文：回合、工具、计划、子智能体、查找
    自动化                   底部：权限或问答、后台输出、队列、输入区
    可观测性                 显示更改 ──> 文件列表 ──> Diff / 行内评论
```

| 区域 | 操作细节与显示条件 |
| --- | --- |
| 工具窗口分组 | 默认状态区从需要关注的任务开始。`starting` 和 `running` 同归运行组。中断任务根据 `interrupted` 信息进入中断组。非紧急的自动化任务归自动化组，自动化遇到权限、错误或额度问题时提升到对应状态组。Swarm 成员和对比候选另有层级关系。置顶和手动分组在普通状态分组上方。 [状态分组][ui-status] · [自定义分组][organize] · [任务列表选择器][list-hook] |
| 搜索、排序与项目 | 搜索会遍历折叠组中的任务，隐藏空结果组。可按创建或更新时间排序。多项目工作区可按所属项目再分组。选中多个任务后拖拽会携带当前选中的任务。自动化任务还可筛选最新与活动、全部或隐藏。 [任务列表选择器][list-hook] · [搜索匹配][task-search] · [侧栏实现][sidebar] · [页头菜单][actions] |
| 任务菜单 | 打开、重命名、归档切换、删除和导出各有命令。复制会话 ID 得到 CLI 自己的 `sessionId`，尚未启动的任务可能没有该 ID。刷新导入会话的入口只在已导入、处于 `ready` 且未在该任务中提交 IDE 消息时可用。 [任务菜单][actions] · [宿主归档、会话 ID 与删除][task-management-ops] |
| 工作目录控件 | 当前检出目录有分支切换入口。创建新 worktree 时选择基准分支。重用已有 worktree 时显示该工作树自己的分支。若已有任务在当前检出目录运行，新任务页会提示这一点并可建议切到新 worktree。 [新任务页工作目录控件][home-isolation] |
| 会话页头 | 以任务的工作目录为环境背景，展示智能体、仓库或分支、压缩提示及适用的终端入口。切分支前检查任务运行状态。协调者可打开 Swarm 面板，并行候选可跳回比较视图。 [会话标题栏][session-header] |

## 2. 前端、宿主与驱动如何串起来

```mermaid
flowchart LR
    A[右侧工具窗口] --> S[会话状态库 store.ts]
    B[新任务 HomeEditor] --> S
    C[会话 SessionEditor] --> S
    S -->|类型化命令与 Channel 订阅| H[ide-host 项目宿主]
    H --> M[项目的 AgentManager]
    M --> P[ACP 子进程或原生协议适配器]
    P -->|回复与工具事件| D[协议归一化]
    D --> T[Conversation 和 Timeline]
    T -->|AgentEvent 增量| H
    H -->|Channel| S
    T --> F[任务 JSON 和子会话记录]
```

- **界面注册**。`src/features/agents/index.ts` 注册工具窗口、新任务和会话编辑器、改动、并行对比、Swarm、自动化及可观测性等入口，也注册发送给 Agent、会话快捷键和编辑器审查集成。`SessionEditor` 可嵌入不同容器，页面位置变化时仍以同一个任务 ID 访问历史。[功能注册][activation] · [SessionEditor][session] · [任务窗口路由][window-routing]
- **宿主命令**。前端通过生成的 TypeScript 绑定调用 `agentCreate`、`agentPrompt`、`agentSubscribe` 等命令。`ide-host` 负责根据窗口找到项目，检查项目是否受信任，校验目标根目录，再调用 `AgentManager`。工作区根、Git、凭据、MCP、技能和项目权限由宿主注入策略或服务。远程宿主的 RPC 也提供命令和流式 Channel。[TypeScript 绑定][bindings] · [宿主接口][ops] · [宿主项目组装][host-project] · [远程 RPC][rpc]
- **三层身份**。IDE 的 `AgentTask.id` 用于任务树、标签、历史和文件改动。CLI 的 `sessionId` 用来恢复或分叉实际对话。运行中的 `Live` 与子进程可以先于任务结束，也可以在进程退出后重新建立。记录的子智能体会话也有自己的会话标识和时间线。一个任务接手换驱动后，可以保留同一份 IDE 历史并绑定新的 CLI 会话。[任务模型][models] · [任务引擎][engine] · [会话归并][conversation] · [接手实现][handoff]
- **协议适配**。常规 ACP 驱动以 stdio 上的逐行 JSON-RPC 连接，例如 `agy acp`、Gemini CLI、Cursor 和 OpenCode。该提交内置 Claude Code 使用 stream-json，Codex 使用 `codex app-server`，Copilot 走原生 headless stdio 驱动并在适用情况下回退 ACP。原生适配器在进程内暴露统一的 ACP 形状，任务层可以复用会话和时间线。内置表仍保留 Claude 与 Codex 的独立 ACP 适配入口，旧任务可以继续使用。[内置驱动][providers] · [连接分派][connector] · [原生适配器][native] · [会话建立][open-session] · [智能体指南][guide]
- **ACP 代际**。`acp/mod.rs` 发送兼容 v1/v2 的 `initialize`，按响应是否包含 `info` 识别代际。v2 用 `session/resume` 对应加载，`auth/login` 对应登录。v2 的提示词请求收到确认后还要等会话 `state_update: idle` 才算回合结束。工具调用、计划、终端和对话分块在 `acp/normalize.rs` 归一化，再传给共享 reducer。[ACP 协商][acp] · [ACP 归一化][normalize]

### 2.1 前端到宿主的接口契约

下表使用 Rust 宿主命令名。前端生成绑定为 camelCase。`task` 参数通常是 IDE 任务 ID，只有外部会话导入等专用命令接收提供商的原生会话 ID。所有代码路径来自同一固定提交。[TypeScript 绑定][bindings] · [宿主接口][ops]

| 入口命令 | 关键字段和返回 | 语义 |
| --- | --- | --- |
| `agent_create` / `agent_create_batch` | 普通任务使用 `NewAgentTask`，含 `projectRoot`、`provider`、`prompt`、`config`、`isolation`、`base`、`worktreePath` 和 MCP、技能、记忆覆盖。批次请求另有多个 `targets` 和可选 `judge`。 | 创建返回任务摘要，批次返回可创建的任务及失败项。`idle` 用于先建任务再运行用户的 `!` 命令，`ephemeral` 用于临时用途，`swarm` 表示协调任务。 [创建请求模型][create-model] · [创建接口][command-create] |
| `agent_prompt` / `agent_unqueue` / `agent_send_queued_now` | 发送用 `task`、`prompt`、`now`。操作队列用 `task`、`queued` ID，移出队列返回对应的 `AgentQueued`。 | `prompt` 保留整条消息的数据和接收者配置。`now` 请求立即处理，后端判定引导还是另起回合。 [消息与队列模型][prompt-model] · [宿主接口][ops] · [队列分派][prompt-dispatch] |
| `agent_respond` / `agent_answer_question` / `agent_cancel` | 普通授权用 `permission` ID 和 `option`。异步问题用 `question` ID 和 `answer`。取消用任务 ID，可带 `subagent`。 | 权限答案和异步问题对应不同等待通道。停止请求后，界面继续等待任务状态确认。 [宿主接口][ops] · [Codex 异步问答][async-questions] · [停止控件][session-composer] |
| `agent_subscribe` / `agent_conversation` / `agent_entries_mobile` | 订阅建立 `Channel<AgentEvent>` 并返回任务摘要。历史读取用 `task` 和可选 `subagent`，移动端支持分页读取位置。 | 列表初始化和历史恢复独立。推送提供条目变更，历史读取返回完整条目或对应历史页和图片引用。 [订阅实现][subscribe] · [会话读取][conversation-ops] |
| `agent_set_config` / `agent_fork` / `agent_rollback` | 配置通过 `option`、`value` 定位。分叉接受可选 `turns`。回滚接受回合位置与 `files`，可返回恢复到输入框的提示词。 | 界面从条目定位回合再发请求，历史修改及文件处理由宿主执行。 [配置与历史接口][history-ops] · [后端回滚][rewind] |
| `agent_changes` / `agent_base_text` / `agent_rollback_changes` | `task`、`view` 和文件路径。`view` 序列化为 `sinceStart`、`group` 或 `lastTurn`。 | 列表、Diff 左侧文本和回滚使用同一对比视图。历史工具记录另有读取入口。 [改动模型][changes-model] · [文件改动接口][changes-ops] |
| `agent_accept_changes` / `agent_unaccept_changes` / `agent_swap_accepted_changes` | 接收用源任务与可选路径，撤销用已接收任务，替换传 `from_task` 与 `to_task`。返回结果可包含各文件的跳过项。 | 对本地检出目录执行应用或恢复，可以部分成功。界面按实际结果提示跳过项。 [接收、撤销与替换接口][accept-ops] · [比较交互][comparison] |

以下是工作树任务的最小字段示意，省略可选的路径复用和会话覆盖。这里的 JSON 属于 IDE 发给宿主的 `NewAgentTask`，后端随后构造发送给 CLI 的 ACP 消息。[创建请求模型][create-model] · [新任务提交][start-task] · [会话建立][open-session]

```json
{
  "projectRoot": "/repo/example",
  "provider": "antigravity-acp",
  "prompt": { "text": "检查当前项目的构建配置", "files": [], "images": [] },
  "config": [],
  "isolation": "worktree",
  "base": "main"
}
```

## 3. 一次任务是怎样运行的

### 3.1 新建与模型选项

1. 新任务页读取已安装的智能体、账号可用模型和动态选项。前端按工作区成员保存草稿设置，用缓存即时显示模型。在切换模型或展开模型设置时，按需补齐该模型的思考强度、上下文容量等选项。支持自定义模型 ID 的驱动可接受未列出的模型，实际接受结果以 CLI 为准。[新任务页][home] · [前端草稿存储][draft] · [新建任务指南][guide-new] · [内置驱动][providers]
2. 模型发现单独走 `acp/discover.rs`。支持 `session/options` 时可先读取选项，否则使用短生命周期的会话，以空 `mcpServers` 避免加载项目 MCP，并且无需发送提示词。需要某个模型的专属设置时，探测其配置。`catalogs.rs` 维护 15 分钟新鲜期、30 秒冷却、并发合并和按启动配置匹配的缓存。已有任务可异步读取新目录，如果运行中无法切换，可在下次发送前恢复会话并尝试应用配置。[模型探测][discovery] · [模型目录缓存][catalogs] · [任务会话指南][guide-session]
3. `startTask` 在提交前保存未保存的文档，然后把项目根、隔离方式、基础分支或 worktree 路径、智能体配置及会话级资源覆盖发送给宿主。宿主验证根和信任后，`AgentManager::create` 分配任务 ID 并准备工作目录与会话，文件基线可延迟到首轮调度。任务状态事件可能先于创建响应到达，前端按任务 ID 去重，收到响应后打开会话。[startTask][start-task] · [新建命令][command-create] · [后端任务创建][create-task]

### 3.2 输入、排队与授权

- **消息载荷**。`AgentPrompt` 包含文字、文件、图片和可选编辑器上下文，也能携带目标智能体与其配置。打开文件的提示只说明用户在看哪个文件。显式文件引用按能力组装成内嵌内容或带 MIME、大小的 `resource_link`。支持 `embeddedContext` 时，最多 32 KiB 的 UTF-8 文件可内嵌。原生 PDF 和音频取决于连接能力及大小，IDE 可先把附件保存到任务宿主的只读暂存区。[消息模型][prompt-model] · [附件暂存][attachments] · [附件能力与上限][attachment-limits] · [上下文指南][guide-context]
- **排队和中途引导**。后端忙时保存结构化 `AgentQueued`，队列项有独立 ID，用户可以编辑、移除、改变发送时机。立即发送时先尝试当前驱动的中途引导能力。成功则加入当前回合，无法引导的消息置于队首并请求取消当前回合，再另起回合发送。切换接收者或同时更改配置的消息会经过正常调度。[输入区实现][session-composer] · [队列分派][prompt-dispatch] · [立即引导实现][steer] · [任务会话指南][guide-session]
- **权限与交互问题**。宿主信任授权、CLI 模式和单条权限请求是不同的判断点。驱动发出 `session/request_permission` 时，后端按可识别请求执行相应规则，其他请求保留 agent 返回的选项和原因，任务进入 `NeedsInput`，用户的回答回到正在等待的请求。显式要求确认或扩大访问范围的操作会经过相应检查。`elicitation/create` 由独立解析器处理表单或 URL，界面还能展示结构化问题、选项及自由输入。[权限处理][ask-permission] · [命令规则][security] · [结构化问答][elicitation] · [任务会话指南][guide-session]
- **继续同一任务**。切换模型通常仍使用原 CLI 会话。改用另一家智能体接手时，任务保持原工作目录，后端建立新的 CLI 会话，并在限定大小内整理最初请求、最近对话和工具结果摘要。历史保留之前由哪些智能体处理，仍运行的后台工作会阻止接手。[任务会话指南][guide-session] · [接手实现][handoff]
- **优化和快捷操作**。优化提示词使用符合条件的模型与只读模式运行临时任务，结果回写输入框草稿，并提供取消与撤销。聚焦输入框、循环切换当前模型思考强度、会话内查找和引用都在前端注册，结合焦点和当前会话能力决定可用性。[提示词优化][optimize] · [功能注册][activation] · [任务会话指南][guide-session]
- **IDE 工作流入口**。测试失败可把错误、位置和输出整理成诊断草稿，Git 提交流程可将待提交差异整理给智能体生成提交说明。输入框的 `!` 命令在任务目录中通过用户 shell 执行，输出进入该任务的工具记录，并供后续消息引用。支持朗读的环境可把回复中的 Markdown 转成可朗读文本，按段交给语音合成。[测试失败入口][test-failure] · [提交说明生成][commit-message] · [任务内 shell][run-shell] · [回复朗读][read-aloud]

### 3.3 时间线与状态同步

- **后端归并**。`Timeline` 将 `session/update` 解成用户消息、回复、思考、计划、工具调用、子智能体、权限和其他条目。工具调用按 ID 合并增量，文本工具输出保留 64 KiB 尾部。`Conversation` 将通知路由到主会话或子会话，并在恢复时与已有历史对齐，避免重放造成重复。[条目类型][models] · [Timeline][timeline] · [Conversation][conversation]
- **快照和增量**。`agent_subscribe` 返回任务摘要快照，并把后续 `AgentEvent` 发到订阅的 Channel。前端先缓冲可能抢在快照之前到达的事件，设置快照后再重放。后端聚合约 40 ms 后按 `(任务, 子会话, 条目下标)` 推送。回复、思考和工具输出可发追加片段及 UTF-16 `from` 偏移，发生结构变化时发完整 `Entry`，回滚时可发 `Truncated`。打开单个任务时按需请求会话内容，增量接不上时由状态库重新加载。[宿主订阅][subscribe] · [事件模型][events] · [订阅与前端状态][store] · [流式批量推送][flush] · [追加事件生成][stream-events]
- **长对话显示**。`SessionEditor` 让流式内容订阅落在会话流，避免每个分块重渲染页头或输入区。`Stream` 管理离屏行、历史分批展示、智能贴底、跳至最新、回合导航和查找。工具行展示状态、可展开输出和可定位的引用，子智能体可以进入自己的对话。对于移动端，支持压缩任务快照、按页请求会话及把大图片独立传输。[会话编辑器][session] · [会话流][stream] · [会话行分组][rows] · [移动端历史接口][ops]

### 3.4 持久化、恢复与会话导入

- **本地持久化**。每个项目的任务文件位于应用数据目录 `agents/<projectKey>/<taskId>.json`。置顶和分组另存 `organization.json`。普通高频保存按 250 ms 聚合，落盘写临时文件并同步后重命名。仅子智能体发生变化时可写 `.subagents` 旁文件，避免反复重写主历史。前端草稿、历史输入和会话打开位置有自己的本地存储。[宿主存储路径][host-project] · [任务组织][organization] · [保存调度][save] · [原子写入和子会话旁文件][atomic-write] · [前端存储][draft]
- **空闲释放与异常中断**。可加载的会话空闲时默认 5 分钟后释放进程，后续输入使用保存的会话身份再启动并加载。关闭应用或连接中断时可记录中断原因，待项目重新打开或网络恢复后按策略恢复。任务列表仍由 IDE 自己的记录恢复。原会话加载失败会显示原因，部分错误会提示再次发送以开始新会话。[任务状态模型][models] · [任务引擎][engine] · [加载错误处理][load-error] · [工具窗口指南][guide-sidebar]
- **外部历史**。扫描器读取 Claude Code、Codex、Copilot、Jcode 的已有会话记录。其他 ACP 驱动按其是否同时支持列出和重新加载来发现 `session/list` 会话。导入将外部会话登记为 IDE 任务，保留原工作目录及会话身份，打开任务后按需加载记录。原生记录与 ACP 列表的导入、分叉可用性有差异，应以相应驱动和工作目录状态为准。[原生历史扫描][external] · [导入入口][import-ui] · [列表和导入实现][import-engine]
- **历史操作**。前端按轮次映射编辑、重试和回滚目标，后台负责按底层会话能力恢复或截断对话，并在选中时处理文件回滚。分叉从指定历史点创建关联的新任务。Markdown 导出从任务历史生成，适合保存一份可读记录。[会话状态库][store] · [任务引擎][engine] · [Markdown 导出][export]

### 3.5 回合状态、命令与失败分支

`Starting`、`Running`、`NeedsInput`、`Ready`、`Failed`、`Limited`、`Archived` 是后端任务枚举。恢复窗口、停止按钮的进度和自动化分组还有各自的数据，不能只用一个状态字符串表达。以下是实际影响界面和任务可操作性的分支。[后端任务状态][models] · [状态分组][ui-status] · [会话输入区][session-composer]

| 时刻 | 后端决策 | 前端可见结果 |
| --- | --- | --- |
| 启动 | 启动驱动、协商能力，按保存的会话 ID 决定加载还是新建。模型目录短暂无结果与 CLI 未安装分别处理。 | 任务进入启动或运行，模型不可用、PATH 不存在或启动探测失败有独立提示。 [新任务页提示][home-isolation] · [会话建立][open-session] |
| 本轮运行时继续输入 | 普通发送追加 FIFO 队列。`now` 先尝试在运行中引导，连接不支持引导时走队首与取消路径。代码再次检查插入的队列项是否仍在，防止在本轮刚结束时取消已经开始的新回合。 | 根据能力显示排队、立即引导或立即发送。接手消息走正常排队，队列可逐项取回编辑、删除或置前。 [队列分派][prompt-dispatch] · [引导资格检查][steer] · [会话输入区][session-composer] |
| 点击停止 | 向当前会话通知取消。工具、权限请求和驱动退出可能在请求后逐步收尾。单个子智能体有独立取消目标。 | 停止按钮跟踪 `pending`、`timedOut`、`landed`，等待中防止重复点击。按钮反馈和任务状态分别更新。 [取消接口与恢复入口][stop-resume-ops] · [停止按钮状态][stop-phase] |
| 普通权限、表单与异步问题 | 权限请求会走策略判定或等待选项响应。ACP 表单和 URL elicitation 经各自解析器处理。Codex 的异步问题通过用户消息形式回复，按问题 ID 关联答案。 | 权限行、独立问题卡和已回答记录分别渲染。任务需要用户时在侧栏显示待处理。 [权限请求][ask-permission] · [异步问答][async-questions] · [问题与权限组件][question-form] |
| 用量受限、断网、重启 | 额度可通过 `Limited` 和额度事件上报。网络等待时可以仍是 `Running`，另带恢复信息。应用重启时，中断记录包含原因及此前是否等待输入，恢复策略结合任务状态和权限配置判断。 | 限额、等待网络和中断提示各自显示。用户可设置任务恢复窗口、尝试恢复或暂时保持中断。 [恢复限流][network-recovery] · [任务状态模型][models] · [恢复提示][session-composer] |
| 回合结束，进程空闲 | 可恢复会话到空闲阈值后释放。仍有后台任务时，空闲计时等到后台任务结束再开始。 | 会话历史仍可浏览。下次发消息按记录重启，与是否仍有进程分开显示。 [空闲释放与后台任务][idle-release] |
| 归档、恢复、删除 | 归档收尾子会话和打开的连接，恢复归档设置为 `Ready`，不必先启动 CLI。显式删除另可选移除受管理的 worktree、将原生记录移至回收站。其他任务仍引用同一记录时有保留逻辑。 | 已归档仍可浏览历史。删除选项与归档的结果不同，确认时由相应操作明确范围。 [任务归档][archive-engine] · [任务删除][delete-engine] · [任务管理接口][task-management-ops] |

### 3.6 对话区怎样组织行和历史

- **通知怎样变成界面行**。`conversationRows` 根据结构化条目建立 UI 行，可将工具和思考按回合分组，`Stream` 用稳定的条目位置处理当前内容和历史页。可见页用修订号更新流式文本，隐藏页重新显示时读取最新值。找到搜索结果、点击回合导航或打开子会话时，可先恢复并定位对应行。[会话行][rows] · [会话流][stream] · [子会话视图][session] · [跳到底部与位置缓存][stream-follow]
- **工具条目分不同信息层**。工具卡包含类别图标、正在执行或结束状态、标题中的可定位路径和可展开详情。详情可为普通输出、带 ANSI 的进程输出、内联 Diff 或文件改动卡。计划通过项目状态渲染清单。子智能体卡以会话 ID 下钻，可以独立定位或停止目标会话。[工具、计划与子会话组件][tool-entries] · [子会话视图][session]
- **手动翻历史时保留视线**。`Stream` 使用观察器与高度缓存控制离屏行，用户上滚后解除自动贴底。重新加载历史时用首条可见行锚定位置，流式增长仍能更新列表底部。移动端页记录首条条目和回合编号，事件索引需要扣除当前页起点。前端忽略已加载版本拥有更多文本的陈旧事件，并在追加偏移接不上时重新取历史。[会话流][stream] · [滚动跟随][stream-follow] · [追加合并与重载][entry-reducer] · [历史页数据][history-page]
- **前端手势与进程动作分离**。引用和优化的撤销更新草稿。编辑上一条或重新生成需要先向宿主调整回合历史，再发送新的提示词。打开某个已归档会话不会自动重启进程，打开位置的选择也只影响视图容器。[会话状态库][store] · [草稿存储][draft] · [任务归档][archive-engine]

例如前端已有主会话第 `4` 项文本 `A😀`，后端追加文字时的 `from` 为 `3`，因为偏移按 UTF-16 单元计数。如果本地条目缺失或偏移与内容对不上，前端重新拉取该任务或子会话历史。工具输出用 `toolOutput` 事件，一旦工具状态、标题或 Diff 等字段变化，会发完整 `entry`。[事件类型][events] · [追加事件生成][stream-events] · [前端合并][entry-reducer]

```json
{
  "type": "append",
  "task": "task-example",
  "subagent": null,
  "index": 4,
  "from": 3,
  "text": "已读取配置"
}
```

### 3.7 ACP 适配器归一化了哪些差异

| 对端输入或操作 | 归一化做法 | 对任务层的作用 |
| --- | --- | --- |
| `configOptions` / 旧版 `models`、`modes` | 优先取结构化 `configOptions`，相应类别缺失时补旧字段。统一成 `AgentConfigOption`，记录通过 `Option`、`Mode` 或 `Model` 接口设置。布尔选项的 UI 值可表示为 `true` / `false` 字符串，实际写入 ACP 时传 JSON 布尔值。 | 页面用相同选择器，传输层仍派发到对应的 RPC，保留驱动给出的初始默认值和当前值。 [配置适配器][config-adapter] |
| v2 `session/prompt` 返回，后续 `state_update` 报 `running` / `idle` | 将该会话的提示词等待状态与会话更新匹配，在当前回合实际结束后才向上返回结束原因。 | 队列中的下一条消息按真正的回合结束推进。 `session/prompt` 的确认时间不会提前驱动 `Ready`。 [ACP 适配器][acp] |
| v2 整条消息、文本 chunk、工具内容及终端 chunk | 归一化为统一会话更新。消息快照与已追加内容比对，避免重复。工具先收到更新也可生成基础条目。终端片段按 ID 缓冲，计划移除和上下文压缩也映射为可呈现的状态。 | 同一个 `Timeline` 能处理消息、工具和计划，宿主不需要为每种驱动建立另一套 UI 事件。 [归一化器][normalize] · [条目 reducer][timeline] |
| `session/load` / `session/resume`、原生回滚 | 根据协商映射加载方法。加载可能重放历史，任务层合并重放。回滚的驱动扩展 `_openidea/rollback` 受任务状态和驱动能力限制，并有建立新会话的备用路径。 | 关闭 UI、释放进程和裁剪历史是独立动作，恢复时仍保留同一个 IDE 任务。 [ACP 适配器][acp] · [会话归并][conversation] · [后端回滚][rewind] |

## 4. 文件改动为什么需要独立实现

| 场景 | 基线与处理 | 主要代码 |
| --- | --- | --- |
| 当前工作区 | 在原目录运行。整个任务对比任务起点，最近一轮对比本轮起点。快照、文件观测和 agent 工具报告共同用于识别改动，尽量排除用户或同时运行任务的写入。任务开始前未提交的内容也可以成为起点。 | [任务改动接口][changes-engine] · [工作副本实现][backend-changes] · [查看改动指南][guide-changes] |
| Git worktree | 以选定的基准分支创建 `agent/<slug>` 分支，通常放在项目旁的 `<项目名>.worktrees` 下，也能重用有效的工作树。任务结束后可自行合并、cherry-pick，或从 OpenIDEA 接收选定文件的改动。接收会保留检出目录中用户已另行改过的冲突文件，并展示跳过项。 | [worktree 实现][worktree] · [宿主工作树目录][worktree-dir] · [接收文件控件][accept-changes] |
| 历史改动和 diff 评审 | 支持对比整个任务和最近一轮，另有从工具记录读出的历史改动。行内评审保存关联任务、文件和行范围，可整理成反馈发回会话。找不到可靠的旧版本时，仍可列出文件并说明无法比较的原因。 | [ChangesTab][changes-ui] · [记录改动][recorded-changes] · [Diff 评审][diff-review] · [评论范围与格式化][diff-comments] |
| 普通编辑器内审查 | 符合设置和权限模式的本地 Git 改动进入待审队列。编辑器装饰显示改词和删除行，保留确认当前内容，撤销按修改前文本恢复。该队列跨回合及重启保存。存在外部冲突、编码不匹配或 Agent 仍在写入等情况时，撤销受限制。 | [后端审查队列][review] · [编辑器扩展][review-ui] · [审查指南][guide-review] |

任务起点、回合起点、CLI 历史快照和 Git 当前 `HEAD` 可能不同。OpenIDEA 因此分别维护会话条目与文件基线。做 OpenAir 对齐时，界面应展示当前比较口径，执行恢复前还要检查预期文件版本和改动归属。[工作副本快照][backend-changes] · [后端改动入口][changes-engine] · [查看改动指南][guide-changes]

### 4.1 从列表到 Diff，具体读的是哪份文件

| 对比口径 | Diff 左侧内容 | 回滚与展示边界 |
| --- | --- | --- |
| `SinceStart` | 任务开始时的文件。已有未提交内容时读保存的起始内容，否则可使用起始提交。 | 用相同视图回滚文件。改名条目的 `oldPath` 决定从旧路径读取左侧。项目中含嵌套仓库时 `repo` 标识对应的仓库。 [改动数据模型][changes-model] · [文件改动接口][changes-ops] |
| `LastTurn` | 最近一轮开始时的工作副本快照，结束时可记录该轮文件数及增删行数。 | 选此口径时回滚仅针对回合起点，之前轮次的成果可以保留。已有历史回合的记录和当前文件列表分开读取。 [改动数据模型][changes-model] · [回合快照与改动][backend-changes] |
| `Group` | 对按提交分组的 worktree，未提交区通常以 `HEAD` 为起点。若任务开始时已存在的未提交内容未被任务提交改过，可按 `fromStart` 使用任务起点。 | 提交组展示提交相对父提交的变更。`dropsEarlierEdits` 标记使用当前口径回滚会丢掉的任务前编辑。 [分组改动模型][changes-model] · [文件改动接口][changes-ops] |
| 记录的改动 | 来自持久化工具记录的 Diff 或受影响路径。检查点清理后仍可能看见文件记录。 | 区分能打开旧内容的记录和只能查看路径的记录。对外部链接 worktree 的部分基线差异，后端可返回 `readOnly` 以禁止此任务回滚。 [记录的改动][recorded-changes] · [改动数据模型][changes-model] · [Diff 打开实现][changes-ui] |

### 4.2 三种容易混淆的恢复动作

1. **编辑消息或回滚对话**。按主时间线的用户回合定位截断点。任务忙时拒绝。若要求回滚文件，先在写入前计划并检查需要恢复的版本。保留有效历史且驱动支持原生回滚时，可请求 `_openidea/rollback`。若没有驱动支持、丢掉所有回合或回滚跨越接手切换，会关闭现有会话，再按剩余历史准备新会话。原消息可送回草稿，前端收到截断事件后更新条目。 [后端回滚与退化路径][rewind] · [会话状态库][store]
2. **回滚选中的改动文件**。任务和回合作为基线，操作只作用于所选路径。点击前用与 Diff 相同的 `view` 获取恢复计划。若文件快照被清理、当前文件已变化或路径不受该任务管理，需显示可恢复性或冲突。检查点留存有按长期不活跃和存储空间清理的逻辑，聊天记录和能否还原某个文件并非同步过期。 [文件改动接口][changes-ops] · [快照读写][backend-changes] · [检查点留存][checkpoint-retention]
3. **接收 worktree 或保留本地审查改动**。接收将 worktree 文件复制到本地检出目录并记录已应用的内容，之后的撤销只恢复仍匹配已应用状态的文件。普通编辑器里的「保留」只是把已经在本地的改动移出待审队列，「撤销」才恢复修改前文本。审查队列在磁盘有索引和基线文本，无法确认旧内容时不提供撤销。 [接收与撤销接口][accept-ops] · [工作树接收账本][worktree] · [审查队列存储][review-store] · [编辑器审查指南][guide-review]

## 5. 多任务、调度与资源扩展

### 并行比较与 Swarm

- **并行比较**。`agent_create_batch` 把同一提示词拆成多个普通任务，共用批次 ID，每个候选有独立的驱动、模型、配置和对话。比较页显示多个对话流、候选用量、改动及文件差异，还可向某个或多个候选追问。可选评审任务聚合已完成候选的产出并生成评分，评审任务的权限有只读限制。接受、切换和撤销候选文件变更由独立路径处理。[批次创建][command-create] · [任务引擎][engine] · [比较界面][comparison] · [评审权限][ask-permission]
- **Swarm**。协调者和成员都是可追踪的任务，每个成员有自己的对话和可用模型。后端保存团队、工作项和消息板，按并发额度和成员状态创建、唤醒、停止或迁移成员。协作工具由专用 MCP 连接提供，通过任务绑定的会话凭据校验成员身份。SSH 成员可在远端工作，分支和提交通过 Git 同步，OpenIDEA 仍管理会话和权限入口。[Swarm 指南][guide-swarm] · [成员调度][swarm] · [专用 MCP][swarm-mcp] · [远程连接][machines] · [Swarm 界面][swarm-ui]

### 自动化

- **两类计划**。项目独立的自动化可按间隔、Cron、一次性或手动触发，可新建会话或复用滚动会话，可在 worktree、当前工作区或纯聊天环境运行。会话的「稍后发送」和 `/loop` 采用会话计划，将到期提示词交给现有任务。设置页配置后台留存、错过计划时的处理及 worktree 清理，具体规则与运行记录在自动化编辑器中管理。[自动化指南][guide-automation] · [计划和运行模型][automation] · [自动化编辑器][automation-ui]
- **后台实现**。`ide-host` 的调度服务使用跨进程租约，按到期发生项在持久状态事务中领取执行，唤醒后按策略处理错过的计划。运行通过 `AgentManager` 建任务或给现有任务发消息。队列保留计划来源，派发前重新核验项目、工作目录和审批约束。应用关闭时继续运行由可选登录服务和后台工作进程承载。[调度与执行][scheduler] · [登录服务][boot] · [计划消息派发][prompt-dispatch]

### 工具、扩展资源与观测

- **MCP 双向接入**。外部 MCP 的配置合并后按智能体和会话覆盖筛选，再作为 `mcpServers` 或原生驱动支持的配置交给 CLI。IDE MCP 则把 IDE 索引、符号、诊断、运行配置、调试等能力提供给符合条件的智能体，宿主可把运行交给 IDE 的运行工具窗口。两边的工具选择、权限和生命周期分别由对应的资源配置及宿主服务处理。[MCP 接入][mcp] · [宿主策略装配][host-project] · [IDE MCP 说明][guide-mcp] · [运行工具窗口接入][mcp-run]
- **技能、记忆与插件**。技能发现读取 `SKILL.md` 及来源信息，规则和记忆汇总 CLI 原生文件与支持的记忆模式，CLI 插件接入其原生安装目录和启用规则。`AgentManager` 读取宿主提供的策略和覆盖，按当前驱动的能力决定能传给会话的内容。前端提供设置页、会话选择器及资源状态面板。[资源生命周期][guide-assets] · [宿主策略装配][host-project] · [新任务资源参数][start-task] · [设置调研](openidea-agent-settings.md)
- **可观测性**。后端记录 MCP、技能、规则、插件、工具等附加和调用信息，把短期资源统计写入项目目录的 `observability-index.jsonl`。会话报告可按回合及子智能体看轨迹和耗时，工作区报告可聚合会话并筛出多次附加但从未调用的资源。可生成 OpenTelemetry Trace JSON，还可按配置导出到 OTLP。带估算的上下文成本和有记录的调用量应分别理解。[数据模型与报告][observability] · [工作区可观测性][observability-ui] · [导出接口][otel]

### 5.1 三种多任务模式的调度和结果归属

| 维度 | 并行比较 | Swarm | 自动化 |
| --- | --- | --- | --- |
| 创建入口 | 新任务页选至少两个候选进入比较模式。`agent_create_batch` 单批最多接收 8 个目标。 | 新任务的 Swarm 开关或提示词组织的协调角色，再由协调者按需添加成员。团队最多登记 8 个工作成员，协调者单独记录。 | 自动化编辑器配置或导入计划，当前会话也可创建稍后发送或循环任务。 |
| 任务关系 | `batchId` 联结候选与评审任务，各候选独立接收同一个初始提示词，后续可单独追问或广播。 | `coordinator`、成员任务、工作项和消息板形成协作关系。成员可读其他成员发布的协作信息。 | 独立计划每次生成执行记录，关联新建或复用的任务。会话计划直接关联任务 ID。 |
| 工作目录 | 默认倾向独立 worktree，比较页可以按候选展示文件对比并选择应用某一结果。 | `Own` 为独立 worktree，`Shared` 使用协调者目录，`Scratch` 为无项目依赖的独立目录。允许的远程环境由主机配置决定。 | 项目任务选本地检出或新 worktree，纯聊天任务可无项目目录。新任务或续用任务由 `NewTask` / `SameTask` 控制。 |
| 结果 | 候选差异、耗时、用量和可选评分卡。应用候选可替换或撤销，清理未选任务是另一操作。 | 看板汇集工作项、成员状态与消息，协调者总结团队结果。可停止整组、恢复，或对成员做迁移。 | 单次运行记录显示运行、待输入、完成、失败或取消，保留时间、来源及相关任务。 |

实现依据包括批次录入的数量限制、Swarm 的成员和工作项模型，以及自动化的工作区、延续和运行状态定义。[后端批次创建][create-batch-engine] · [并行比较界面][comparison] · [Swarm 状态与任务][swarm] · [自动化模型][automation]

### 5.2 Swarm 如何分派和唤醒

1. 新任务页选择 Swarm 后，创建请求带 `swarm: true`，创建的任务成为协调者。团队数据保存成员角色、成员任务、工作项、当前团队状态和消息序号。每个成员有自己工作目录及模型配置。 [新任务提交][start-task] · [Swarm 状态与任务][swarm]
2. 协作连接由三个专用工具组成。`swarm` 管理成员和工作进展，`post_message` 追加消息，`read_board` 按序读取消息板。宿主根据成员会话身份验证请求，任务结束或连接关闭后取消相应授权。 [协作工具定义][swarm-tools] · [专用 MCP 服务][swarm-mcp]
3. 宿主综合指定主机、可用驱动和各机器并发槽安排成员。新消息可以点名一个角色或群组，调度器使用消息序号和成员的读取进度避免重复唤醒。无人可接时成员等待，整体停用后调度不会按新消息自动恢复，直到用户显式恢复。 [成员唤醒][swarm-wake] · [Swarm 运行循环][swarm-loop] · [停止与恢复][swarm]
4. 远程连接负责成员的执行环境和协作通道。成员迁移时会检查并收尾当前回合，然后在目标机创建会话并携带受限的上文。`Shared` 与 `Own` 对 Git 工作目录及同步的要求不同，远程连接和文件同步各有独立的完成条件。 [Swarm 远程指南][guide-swarm] · [远程连接][machines] · [成员迁移][swarm-move]

### 5.3 自动化如何防止重复派发

- **计划与运行记录**。持久化 `state.json` 保存任务计划、下一次触发、运行记录和会话计划。项目自动化和会话计划用各自的关联字段，运行记录区分手动与计划触发。进程用 `scheduler.lock` 确认调度所有权，状态写入另有 `state.lock`。 [调度状态与锁][scheduler] · [计划模型][automation]
- **到期分派**。一次 tick 先争取租约并等系统从睡眠或网络等待中恢复，然后在事务中以稳定的 `occurrence_id` 领取到期项并推进计划。已经存在同一发生项或同一计划的活跃派发时，合并或跳过。时间过期和最大次数可停止继续触发。漏跑采用计划覆盖或全局策略，支持聚合后补一次或跳过。 [到期领取与去重][automation-tick] · [自动化指南][guide-automation]
- **派发约束**。项目受信任、文件目录和有效的审批上限在真正启动时再检查。`SameTask` 或当前会话定时发送若撞上运行中的回合，会排入普通队列，但保留 `ScheduledTurnMeta`。在队首再次校验时若不满足约束，调度器可暂停该计划并报告原因。任务已经显示一次待处理运行时，重复手动触发也会先检查是否已有活动运行。 [计划消息派发][prompt-dispatch] · [会话计划投递][automation-deliver] · [调度实现][scheduler]

### 5.4 工具配置如何到达某个回合

| 资源 | 解析层与优先顺序 | 用户能看到的状态 |
| --- | --- | --- |
| 外部 MCP | 项目同名服务覆盖用户配置，插件投影的服务排在独立配置后。用户可用会话覆盖调整启用状态，即使默认智能体筛选不包含该 provider，也可显式启用已批准的服务。尚需项目批准的条目必须先通过审批。 | 选择器显示默认、会话覆盖及锁定原因。会话开始或重连时按驱动支持的 MCP 传输构造配置。 [后端 MCP 合并][mcp-resolve] · [会话 MCP 选择][mcp-ui-resolve] |
| IDE MCP | 宿主设置总开关，普通任务按会话默认注入。Swarm 默认不随同开放 IDE MCP，但可以有单独的会话覆盖和专用协作连接。IDE MCP 工具另有自己的授权路径。 | 关闭总开关时该条目锁定。会话资源和统计区可以区分 IDE 工具与外部服务。 [会话 MCP 选择][mcp-ui-resolve] · [专用协作 MCP][swarm-mcp] · [IDE MCP 指南][guide-mcp] |
| 技能 | 从各 CLI、用户、项目和插件目录发现技能并去重，按全局、工作区及会话规则解析 `auto`、`slash-only` 和 `off`。对于支持的驱动，把激活技能暂存到会话目录再交给 CLI。 | 会话可看到启用模式、来源和禁用状态。原生扫描和是否能禁用已有 CLI 技能仍有提供商差异。 [发现、解析及暂存][skills-engine] · [资源生命周期][guide-assets] |
| 规则、记忆与 CLI 插件 | 规则和原生记忆来自对应 CLI 和项目目录。记忆支持能力按驱动区分，例如向能够执行该策略的 Claude、Codex 原生驱动构造每会话记忆元数据。插件按原生安装和启用配置投影可用资源。 | 页面可展示来源与覆盖结果，能浏览的资源和能在当前驱动运行时强制执行的覆盖有各自范围。 [记忆实现][memory-engine] · [宿主资源策略][host-project] · [设置调研](openidea-agent-settings.md) |
| 可观测性 | 后端按整段会话、1 起算的回合或子会话生成报告。资产分为 `Invoked`、`LoadedOnly`、`Unused`。技能调用可来自技能工具、斜杠调用或读取技能文件。 | 时间线可展示模型、工具、MCP、技能、记忆和子智能体 span。工具真实调用与基于配置的成本估算分别展示，前端还提供浏览器或测试环境的本地推导。 [报告与轨迹模型][observability] · [前端报告模型][observability-client] |

## 6. 映射到 OpenAir 的现有结构

| OpenIDEA 模块 | OpenAir 已有对应点 | 后续对齐时应验证的差异 |
| --- | --- | --- |
| `AgentsView`、`HomeEditor`、`SessionEditor` | Kotlin/Swing 工具窗口，JCEF `HomeView`、`SessionView`，宿主桥接 | 任务状态、标签位置、未读、搜索和结构化事件在各入口一致。已有会话视图可以承载新控件，不必改变现有宿主分层。 |
| `ProviderSpec`、ACP `Dialect`、`AgentCatalogs` | `ProviderRegistry`、`AcpDialect`、`AcpNormalizer`、`ModelDiscoveryService` | 三种被支持的 ACP CLI 各自上报的配置、恢复、分叉、引导及附件能力。按选项和能力呈现入口，避免把 OpenIDEA 的原生驱动专属行为当成 ACP 通用能力。 |
| `AgentManager`、`Conversation`、`Timeline` | `TaskManager`、`TaskStore`、`TimelineReducer` | 历史与运行句柄分离，频繁追加、长对话、断线重连、权限等待、清理和子会话读写的表现。新增跨桥字段需同步 Kotlin 和 TypeScript。 |
| `worktree`、`review`、`ChangesTab` | `WorktreeManager`、`ChangeTracker`、`NativeDiffOpener` | 核对任务或回合基线、文件归属、并发任务和未提交内容。评估是否要在现有 DiffManager 之外增加逐处审查队列和行内评论流程。 |
| 批次对比、Swarm、自动化、可观测性 | 任务、会话、worktree 和设置已有部分基础 | 并行批次与协作成员是不同的调度模型。持久化调度、远端执行、统计索引和 IDE MCP 有各自的后端依赖。OpenAir 的设置和编辑区仍受原生 Swing、离线 JCEF 与最小平台依赖约束。 |

建议后续按依赖顺序评估现有功能。先验证任务、流式消息、排队、审批及恢复，再完善文件基线和 Diff，最后针对资源管理与高级调度分别确定支持范围。[OpenAir 贡献指南](../AGENTS.md) · [现有架构与路线图](design-and-roadmap.md) · [OpenIDEA 设置调研](openidea-agent-settings.md) · [OpenAir 任务管理器][oa-task] · [OpenAir Bridge][oa-bridge]

### 6.1 OpenAir 当前差异与验收场景

| 对齐点 | OpenAir 当前实现 | 可据此做的验收 |
| --- | --- | --- |
| 流式会话与重连 | 当前 Kotlin 宿主以 `entriesUpdated` 更新整份任务时间线，子会话另有 `subagentEntriesUpdated`，而 OpenIDEA 支持追加偏移。若保留现有快照方式，语义上应继续由宿主管理历史。若引入增量，再补版本、缺失检测和重载。 | 测试连续 chunk、含 emoji 文本、缓冲上限、切换标签页和窗口重连，验证末段完整且不会重复。 [OpenAir Webview 类型][oa-web-types] · [上游追加合并][entry-reducer] |
| 忙时消息和立即发送 | OpenAir 直接发送可传 `AgentPromptPayload` 的文字、文件和图片。目前 `sendMessage` 忙时存入 `AgentQueued` 的是文本，`sendQueuedNow` 先置前再请求停止。OpenIDEA 队列保留完整载荷，并有原生引导的分流。 | 分别测试带文件、纯图片、连发多条、取回编辑和本轮恰好结束的情况。确认什么时候应标「排队」「立即引导」或「停止后发送」。 [OpenAir 任务管理器][oa-task] · [上游消息模型][prompt-model] · [上游队列分派][prompt-dispatch] |
| 历史点分叉与回滚 | OpenAir 的 `forkTask` 复制指定条目范围，若连接存活且支持 fork 会调用远端 fork。`rollbackToEntry` 目前裁剪本地时间线，文件回滚另有 `rollbackChange`。OpenIDEA 回滚按轮定位并协调 CLI 会话和工作副本。 | 同时比较 IDE 显示历史、CLI 实际收到的历史和当前工作文件。验证无原生 fork/rollback 能力、两家驱动之间接手、无可用快照、用户已编辑过文件时的行为。 [OpenAir 任务管理器][oa-task] · [上游后端回滚][rewind] |
| 目录与改动 | OpenAir 已有 worktree、文件快照及 IntelliJ DiffManager。OpenIDEA 额外区分整个任务、最近回合、按提交分组和历史工具记录。 | 用任务开始前已有未提交文件、两条并行任务、改名以及接收后用户再次编辑的情形核对。回滚前应显示将恢复的口径和跳过结果。 [OpenAir 快照][oa-changes] · [OpenAir worktree][oa-worktree] · [上游改动模型][changes-model] |
| 模型、审批和工具支持 | OpenAir 以实际 ACP 协商结果填模型、选项及工具权限。OpenIDEA 部分行为来自 Claude、Codex、Copilot 的原生适配。 | 给 Claude、Codex、AGY 分别验证能力。用不支持模型切换、未上报引导、授权请求被取消、MCP 服务未批准的样本检查回退和提示。 [OpenAir ACP 客户端][oa-acp] · [上游驱动注册][providers] · [上游会话 MCP 选择][mcp-ui-resolve] |
| 自动化与协作 | OpenAir 已有普通任务、多会话、文件快照和 worktree。调度领取、并行候选归属、跨进程重启、远程成员及统计留存需另有契约。 | 针对目标功能分别验证同一发生项不会重复派发、取消或恢复后任务关系正确、用户改动不会被替换。与 IDE 工具或远程通信相关的方案需对照离线 JCEF 约束。 [OpenAir 贡献指南](../AGENTS.md) · [上游调度器][scheduler] · [上游 Swarm][swarm] |

上游测试可作为后续对齐的行为参考。ACP 测试包含双代协商和免新建会话的选项查询，Codex 测试覆盖会话写锁冲突与重试，前端测试覆盖并行比较创建、评分面板、应用与撤销，以及提示词优化在缺少只读能力时的控件状态。[ACP 测试][acp-tests] · [Codex 写锁测试][writer-tests] · [并行比较测试][compare-tests] · [提示词优化界面测试][optimize-tests]

[guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx
[guide-new]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L42-L80
[guide-session]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L82-L118
[guide-changes]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L120-L124
[guide-review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L126-L141
[guide-context]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L143-L148
[guide-sidebar]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L150-L160
[guide-swarm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L299-L349
[guide-automation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L351-L360
[guide-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/mcp.mdx
[guide-assets]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agent-resources.mdx
[activation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/index.ts#L200
[sidebar]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentsView.tsx
[actions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/taskActions.ts
[home]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/HomeEditor.tsx
[composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/Composer.tsx
[terminal]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/terminalAgent.ts
[session]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionEditor.tsx
[stream]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/Stream.tsx
[rows]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/conversationRows.ts
[session-composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionComposer.tsx
[store]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts
[start-task]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts#L2150-L2225
[draft]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/storePersistence.ts
[window-routing]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/taskWindowRouting.ts
[optimize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/optimizePrompt.ts
[test-failure]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/testFailure.ts
[commit-message]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/commitMessage.ts
[read-aloud]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/readAloud.ts
[export]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/exportMarkdown.ts
[import-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ImportSessionsDialog.tsx
[changes-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/ChangesTab.tsx
[accept-changes]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/ChangesTab.tsx#L1400-L1437
[recorded-changes]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/recordedChanges.ts
[diff-review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentDiffReview.tsx
[diff-comments]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/diffReviewComments.ts
[review-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/review/editor.ts
[comparison]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ParallelComparisonEditor.tsx
[compare-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/parallelComparison.test.tsx
[optimize-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/composerOptimizePrompt.test.tsx
[swarm-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmPanel.tsx
[automation-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AutomationsEditor.tsx
[observability-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/WorkspaceObservabilityEditor.tsx
[bindings]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/bindings.ts
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs
[subscribe]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L37-L75
[command-create]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1028-L1084
[host-project]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L1725-L1896
[rpc]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/rpc.rs
[worktree-dir]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L4030-L4041
[scheduler]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs
[boot]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/boot.rs
[mcp-run]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/mcp/run/agent.rs
[otel]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4403
[engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs
[attachment-limits]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L282-L290
[connector]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L2075-L2094
[organization]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L2218-L2256
[import-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L2922-L3170
[create-task]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3285
[prompt-dispatch]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3929-L4082
[run-shell]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L4055
[changes-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L6178-L6414
[save]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L8858-L8954
[flush]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L9087-L9116
[steer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10584
[open-session]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L11290
[load-error]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L11723-L11765
[ask-permission]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L12676
[atomic-write]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L15362-L15405
[stream-events]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L15870
[models]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs
[prompt-model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L643-L714
[events]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L1560-L1638
[providers]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L17-L151
[native]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/native/mod.rs
[acp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/acp/mod.rs
[acp-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/acp/tests.rs
[writer-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/writer_conflict_tests.rs
[normalize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/acp/normalize.rs
[discovery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/acp/discover.rs
[catalogs]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/catalogs.rs
[attachments]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/attachments.rs
[conversation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/conversation.rs
[timeline]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/timeline.rs
[handoff]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/handoff.rs
[external]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/external.rs
[security]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/security.rs
[elicitation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/elicitation.rs
[worktree]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/worktree.rs
[backend-changes]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/backend_changes.rs
[review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/review.rs
[swarm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs
[swarm-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm_mcp.rs
[machines]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/machines.rs
[automation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/automation.rs
[mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/mcp.rs
[observability]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs
[oa-task]: ../src/main/kotlin/com/openair/session/TaskManager.kt
[oa-bridge]: ../src/main/kotlin/com/openair/ide/bridge/BridgeProtocol.kt
[accept-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1758-L1790
[archive-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L5342-L5379
[async-questions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/async_questions.rs
[automation-deliver]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1543-L1677
[automation-tick]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1384-L1539
[changes-model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L1440-L1524
[changes-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1694-L1756
[checkpoint-retention]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/checkpoint_retention.rs
[config-adapter]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/config.rs#L510-L710
[conversation-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L678-L795
[create-batch-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3613
[create-model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L1343-L1429
[delete-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L5974
[entry-reducer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts#L990-L1059
[history-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1225-L1256
[history-page]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/historyPage.ts
[home-isolation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/HomeEditor.tsx#L685-L812
[idle-release]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10145-L10263
[list-hook]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/useTaskList.ts
[mcp-resolve]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/mcp.rs#L45-L225
[mcp-ui-resolve]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/mcpModel.ts#L319-L373
[memory-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs
[network-recovery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L9694-L9764
[oa-acp]: ../src/main/kotlin/com/openair/acp/AcpClient.kt
[oa-changes]: ../src/main/kotlin/com/openair/vcs/ChangeTracker.kt
[oa-web-types]: ../webview/src/bridge/types.ts
[oa-worktree]: ../src/main/kotlin/com/openair/vcs/WorktreeManager.kt
[observability-client]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/observabilityModel.ts
[organize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/organize.ts
[question-form]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/QuestionForm.tsx
[review-store]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/review/store.rs
[rewind]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L4547-L4700
[session-header]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionHeader.tsx
[skills-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs
[stop-phase]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionComposer.tsx#L124-L154
[stop-resume-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1512-L1540
[stream-follow]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/streamFollow.ts
[swarm-loop]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L770
[swarm-move]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2100
[swarm-tools]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2925-L2987
[swarm-wake]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L306-L323
[task-management-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1628-L1691
[task-search]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/taskSearch.ts
[tool-entries]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/toolEntries.tsx
[ui-status]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/model.ts#L233-L272
