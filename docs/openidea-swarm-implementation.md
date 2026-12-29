# OpenIDEA Swarm 实现原理

本文以 OpenIDEA 提交 `4a2d2164fb300cf03887681357ce5b5ee038f727` 为准，追踪 Swarm 从前端入口、成员创建、消息板调度，到工作树、SSH、持久化及 UI 同步的实现。与[智能体功能调研](openidea-agent-implementation-overview.md)及[智能体设置调研](openidea-agent-settings.md)使用同一源码快照。本文结论来自源码、官方指南和上游测试用例，未运行客户端或 SSH 集成测试。[官方指南][guide] · [后端主实现][swarm] · [前端面板][panel]

## 1. Swarm 怎样组织任务

一个 Swarm 由**协调者任务、成员任务和团队消息板**构成。协调者是用户直接对话的真实智能体，负责提出分工、创建成员、整理进展和给出总结。成员同样是完整的 IDE 任务，各自拥有驱动、模型、会话、工作目录、工具调用及权限状态。一个成员还能为自己的分工添加助手，助手通过 `parent` 记录汇报对象。[类型与关系][types] · [协调者及成员提示][guides] · [官方指南][guide]

分工本身来自智能体调用协作工具。宿主负责验证成员、分配机器、创建任务、保存消息及根据消息唤醒接收者。看板上的 `waitingOn` 表示工作项记录的等待关系，实际自动唤醒主要依据消息的 `@` 寻址与成员游标。并行模型对比则由宿主把同一提示词发给多个候选，候选之间没有这套协作消息板。CLI 自身产生的子智能体也有独立的 ACP 子会话机制。[协作工具][tools] · [工作项写入][track] · [调度判定][step] · [并行对比][comparison] · [子会话视图][session-ui]

```mermaid
flowchart LR
    U[用户] --> C[协调者 AgentTask]
    C -->|添加成员和登记工作项| M[OpenIDEASwarm 私有 MCP]
    W[成员 AgentTasks] -->|读板、发帖、添加助手| M
    M --> A[AgentManager 中的 Swarm 状态与调度器]
    A -->|持久化| B[state.json 和 board.jsonl]
    A -->|启动任务或投递下一轮| C
    A -->|分配槽位、同步分支、投递下一轮| W
    A -->|AgentEvent| V[任务树和 Swarm 面板]
```

| 层 | 关键职责 |
| --- | --- |
| 前端 | `HomeEditor` 和 `SessionComposer` 传入 Swarm 意图，`swarm.ts` 管理团队快照和消息缓存，`SwarmPanel` 渲染团队及操作入口。 [入口与提交][frontend-submit] · [前端状态库][swarm-ui] · [面板][panel] |
| IDE 宿主 | 为项目创建 `AgentManager`、启动调度器、注入 SSH 主机实现，按当前窗口提供查询和控制命令。 [项目装配][host-start] · [SSH 主机注入][host-machines] · [宿主命令][ops] |
| 任务引擎 | 延用普通任务的新建、回合、会话恢复、权限请求和历史持久化。`AgentTaskSwarm` 把任务挂到团队的一个席位。 [新任务分派][task-create] · [席位模型][types] |
| 团队调度 | `Swarms` 保存成员表、消息、工作项和有限的运行观察状态，判定分配、唤醒、静默、失败、完成和停止。 [运行与存储][storage] · [调度判定][step] |
| 协作与执行 | `SwarmMcp` 提供项目级私有消息板入口，`Machines` 抽象远程 CLI、工作目录、Git 同步和私有 MCP 转发。 [私有 MCP][private-mcp] · [机器接口][machines] · [SSH 实现][ssh] |

## 2. 数据模型与持久化

| 结构 | 主要字段 | 用途 |
| --- | --- | --- |
| `AgentTaskSwarm` | `swarmId`、`member` | 保存在普通 IDE 任务上，把任务反向关联到团队。协调者的成员名固定为 `coordinator`。 |
| `AgentSwarm` | `id`、`title`、`coordinator`、`projectRoot`、`state`、`createdMs`、`head`、`members` | `coordinator` 为 IDE 任务 ID，`head` 为最新帖子序号。团队状态为 `running`、`stopped`、`done`。 |
| `SwarmMember` | `name`、`task`、`provider`、`model`、`effort`、`workspace`、`owns`、`parent`、`want`、`machine`、`queued`、`removed`、`removedSeq` | `task` 在协调者创建中或成员排队、预留启动时可为空。`want` 是期望主机，`machine` 是实际分配，实际值为空表示本机。`parent` 保存直接汇报对象。 |
| `SwarmPost` | `seq`、`author`、`text`、`timeMs`、`mentions`、`workItems` | 每个团队内单调分配序号。文本帖用于沟通和唤醒，工作项帖用于读出每项最新状态及回放。 |
| `SwarmWorkItem` | `id`、`thread`、`title`、`owner`、`state`、`summary`、`waitingOn` | 用稳定 ID 更新。状态是 `planned`、`running`、`inReview`、`blocked`、`done`。同一 `thread` 在总览里归为一条工作线。 |
| `Run` / `Seen` | `swarm`、`posts`、`idleTicks`，以及每成员上次所见的运行、回合起始序号、广播标记、已报告错误时间 | 成员身份和可恢复游标在持久化团队数据里。`Seen` 和 `idleTicks` 是内存观察，加载团队时重新初始化。 |

字段及序列化定义见后端模型。`AgentStatus` 属于普通任务，由 UI 派生出成员状态。团队阶段、工作项进度和成员是否还在运行都能分别变化。[团队数据类型][types] · [运行状态与存储][storage] · [成员状态与任务树][swarm-ui]

### 2.1 消息序号和四个成员位置

| 字段 | 更新时机 | 调度含义 |
| --- | --- | --- |
| `briefSeq` | 分工以 `@成员` 文本入板时设置。 | 启动成员时按这个序号找回原始 brief。初始分工直接作为首条消息，因此同时预置该成员的 `readSeq` 和 `wokenSeq`。 |
| `readSeq` | `read_board` 返回新帖时推进，某些自动唤醒完整带入当前批次时推进。成员自己发帖时也推进到该帖之前。 | 表示后端已计入成员阅读位置的消息序号，而非用户在界面实际看过的行号。 |
| `wokenSeq` | 安排自动唤醒时记下当时的整个消息板 `head`。 | 避免同一批消息反复触发回合。只要 `seq <= max(readSeq, wokenSeq)`，该帖不能再次触发普通点名唤醒。 |
| `postSeq` | 该成员自己发帖时写入最新序号。 | 成员回合结束时与 `Seen.headAtStart` 比较，判断该回合是否有汇报。 |

消息会先去掉首尾空白，最多保留 20,000 个字符。转进智能体上下文时，每帖引用最多 2,000 个字符，每批最多 30 帖。`record_post` 更新 `head`、追加日志、保存快照并发布事件。工具返回的是带序号的文本摘录，消息板仍存有原始帖子。[消息写入][post] · [引用与唤醒文本][wake-text] · [成员创建游标][enqueue] · [读板 API][board-tools]

### 2.2 磁盘目录及恢复顺序

```text
<应用数据>/agents/<projectKey>/
  <taskId>.json                # 普通任务、会话和 Swarm 席位
  swarms/<swarmId>/
    state.json                 # 团队状态、成员、游标、head
    board.jsonl                # 每行一条 SwarmPost
```

- 项目初始化时从任务存储目录下的 `swarms` 加载团队。`state.json` 无法解析时跳过该团队，`board.jsonl` 中不能解析的行会被跳过。团队快照用原子写入，消息板用追加写入，读板后只变更游标时保存快照即可。 [项目存储目录][host-start] · [团队加载和写盘][storage] · [存储目录函数][storage-path] · [读板 API][board-tools]
- 写帖按追加日志、保存状态、发送事件的顺序执行，写入错误在相应方法内记录日志。这两份文件与普通任务文件分开写入。代码体现的是可恢复游标和单文件原子性，进程崩溃跨越多个写入点时需要分别核对三份数据的状态。 [消息写入][post] · [团队存储][storage] · [任务建立与保存][task-run]
- `board.jsonl` 兼作工作项修订历史。`latest_work` 按工作项 ID 取后来一次更新。前端 `workAt` 可以只折叠截至指定帖子的历史，从而回放工作项和等待关系，无需为每个时间点保存一张完整看板。 [团队数据类型][types] · [工作项更新][track] · [工作项回放][work-ui] · [蜂巢视图][hive]

## 3. 协调者如何建立

### 3.1 新建 Swarm

1. 新任务页支持 Swarm 开关或从消息开头识别 `/swarm`。前端去掉命令前缀，按普通新任务提交项目、工作目录策略和模型选项，并额外传 `NewAgentTask.swarm: true`。编辑区把智能体选择器标为协调者。新建页的比较模式与远程 IDE 窗口会限制该入口。 [新建界面][home] · [前端提交][frontend-submit] · [命令解析][swarm-command]
2. `AgentManager::create` 将带 Swarm 标记的请求交给 `create_swarm_coordinator`。它先建立团队 `Run` 和临时协调者席位，再通过普通 `create_with_meta` 创建实际任务。该任务仍可用用户选定的本地检出或 worktree。席位 `Shared` 表示协调环境，成员仍根据创建者的实际工作目录决定自己的工作方式。 [任务入口][task-create] · [创建团队][create] · [成员工作目录][member-task]
3. 创建任务时把 `COORDINATOR_GUIDE` 放进首轮上下文。指南描述分工、汇报、审阅和收尾，并指出协作工具。普通任务建立会话时发现 `task.swarm`，为本次连接附上 `OpenIDEASwarm`，再把提示词发给协调者。创建成功后写回实际协调者任务 ID，并保存、发布团队快照。创建失败时从内存移除刚建的团队。 [提示模板][guides] · [任务启动前注入][task-run] · [会话 MCP 配置][session-mcp] · [创建团队][create]

### 3.2 把已有任务升级为协调者

`SessionComposer` 对可继续的本地普通任务提供 Swarm 开关和 `/swarm`。该次发送携带 `AgentPrompt.swarm`。如果已有回合在跑，消息可以进入普通队列，`steer` 会拒绝把 Swarm 升级直接塞进正在运行的回合。实际轮到这条消息派发时才执行 `prepare_swarm`。归档任务、远程成员、临时任务、已有 Swarm 的普通成员及仍有后台工作或运行中子智能体的任务会受到限制。[会话入口][session-composer] · [任务发送和队列][prompt-flow] · [限制中途引导][steer] · [队首升级][promote-dispatch] · [升级实现][promote]

升级保留原 IDE 任务 ID 和工作目录。宿主持有该任务的连接锁，关闭旧连接，然后为下一轮重建带私有 MCP 的连接。原会话可恢复时继续使用原会话身份，不可恢复时清空旧 `sessionId`，保留 IDE 历史并以接手上下文建立新会话。已有协调者再次收到该标记时复用原团队。升级失败时，任务状态会记录错误，提示词留在队首供后续处理。[升级实现][promote] · [队首失败处理][promote-dispatch] · [升级测试][promote-tests]

## 4. 私有协作工具怎样调用宿主

| 连接方式 | 上游行为 |
| --- | --- |
| 本机驱动支持 HTTP MCP | Agent 会话的 MCP 列表加上 `OpenIDEASwarm` 的 loopback `/mcp` 与会话 Bearer。私有监听器在首次需要时创建，同一项目的活跃会话可复用监听器。 |
| 本机驱动只支持 stdio MCP | 启动 OpenIDEA 自己的 `--swarm-mcp-stdio` 桥接。CLI 通过 stdio 发 MCP，桥接进程用当前会话的端口和凭据转发到同一个 loopback 私有入口。 |
| SSH 成员 | 远端驱动须支持 HTTP MCP。原生 Codex 单独按支持处理。SSH 的反向隧道把远端 loopback 端口送回本机监听器。端口租约随成员会话管理。 |
| 缺失匹配能力 | 没有可用 MCP 传输时，会话建立报错。上游这套本地 stdio 适配仍依赖其内部 HTTP 监听。 |

私有监听器独立于普通 IDE MCP 的发现文件和总开关，仅列出 Swarm 的三个工具。每个运行的 agent peer 都收到自己的会话凭据，服务端通过凭据找到任务，检查 peer 仍有效、团队与席位匹配且成员未被移除，再按任务定位团队。成员的活动连接释放时，RAII 守卫移除凭据，SSH 隧道租约随会话释放。远端成员的会话参数不会继承本地的额外工作区根、普通 MCP、技能或记忆传递配置。 [私有监听器和安装][private-mcp] · [凭据所有权][credential] · [HTTP 授权][http-mcp] · [stdio 桥][stdio-mcp] · [活跃席位判断][active-seat] · [本机与远端会话参数][session-mcp]

本机 Swarm 会话默认关闭内置 IDE MCP，但保留用户明确设置的会话覆盖。`OpenIDEASwarm` 在会话安装阶段单独加入，避免与同名配置重复。 [默认 MCP 覆盖][default-mcp] · [会话 MCP 安装][session-mcp]

### 4.1 工具、权限及副作用

| 工具 / 动作 | 参数与效果 | 后端边界 |
| --- | --- | --- |
| `swarm` / `add` | `members` 提供名称、职责、brief、可选驱动、模型、工作目录和机器。可用 `n` 复制同一分工，或 `tasks` 为多个分片生成编号成员。 | 每队最多 8 个尚在名单的工作成员，协调者另计。添加者可建立自己的助手，成员会记录 `parent`。已停止团队拒绝添加。旧动作 `plan` 走同一路径。 |
| `swarm` / `track` | `items` 是有稳定 ID 的工作项目录，包含线程、标题、负责人、状态及可选等待对象。 | 只有协调者可写，一次 1 到 64 项。过滤没有变化的项，变更写成结构化帖子。此类帖子不会从文本抽取 `@` 来唤醒成员。 |
| `swarm` / `status`、`agents`、`guide` | 查看团队和成员、驱动模型与主机，或拿回对应角色的说明及原始分工。 | 工具上下文决定当前是哪一个团队。成员说明会按自己的分支和位置生成。 |
| `swarm` / `model`、`remove`、`title` | 改模型、思考强度或提供商，移除成员，或改团队标题。 | 协调者可管成员。普通成员可改自己或自己的助手，只能移除自己添加的助手。团队改名由协调者调用。宿主 UI 另有受项目范围和信任约束的命令。 |
| `post_message` | `text` 写入看板，返回新序号。不识别的 `@` 会在工具结果里提示。 | 发帖人的身份从会话绑定取得。识别得出的目标才可能被唤醒，错误点名仍可留下帖子。 |
| `read_board` | 可选 `since` 指定起点，省略时从本成员的 `readSeq` 之后读取，最多 30 帖。 | 按序查看团队帖子，向前推进本成员的持久游标。显式传历史起点可重读，不会倒退当前游标。 |

工具 schema、权限判断、团队边界和发帖效果都在后端。提示中建议协调者发什么、成员何时汇报属于协作约定，项目分工和代码内容仍由模型生成。[工具 schema][tools] · [工具分派][board-tools] · [模型切换][switch-model] · [工作项校验][track] · [角色提示模板][guides]

## 5. 成员创建、主机放置与权限配置

### 5.1 从分工到普通任务

1. `parse_members` 展开分片。后端验证名称和 brief、检查成员重名与队伍上限，并对已知驱动目录中的显式模型做校验。组名例如 `tester` 展开为 `tester-1`、`tester-2`，因此之后可用 `@tester` 寻址这一组。 [成员参数解析][parse-members] · [成员验证及批量创建][validate] · [点名规则][mentions]
2. `enqueue_member` 选槽位后重新在团队锁内检查名称、成员数，登记成员和 brief。找到槽位时先预留、再并发创建普通任务。临时满载时登记 `queued: true` 而不启动进程。一次添加可以部分成功，错误会注明已开始或已排队的名单，重试时只需要对未成功的分工重新发起。 [批量添加与部分成功][validate] · [登记与启动][enqueue]
3. `create_member_task` 组装普通 `NewAgentTask`，沿用协调者项目根以及 MCP、技能、记忆覆盖，使用成员自己选定的驱动和配置。首条消息是 brief 加宿主注入的成员提示，包含成员名、汇报对象、团队名单以及实际工作位置。启动成功时绑定 IDE 任务 ID，失败时移出未启动条目、释放名字，并向上级写一条 `[error]`。 [成员任务构造][member-task] · [成员提示][guides] · [启动成功和失败处理][enqueue]

### 5.2 机器分配与工作目录

| 条件 | 放置与隔离结果 |
| --- | --- |
| 未指定机器 | 优先本机且本机有空位，否则挑可用剩余槽最多的机器，同余量按候选列表顺序。 |
| 指定机器 | 校验机器存在、设定允许且具有该驱动。机器满时在该机排队。机器停用或驱动不可用时报告不可执行原因。一个用户请求开头只有一个可识别的远程主机点名时，宿主会将该要求应用于相应的成员添加。 |
| 本机 `own` | Git 可用时建立自己的 worktree，基准取添加者的分支或 base。缺少 Git 时，依项目环境回退到共享项目目录。 |
| 本机 `shared` | 添加者在普通检出时共用项目目录，添加者在 worktree 中则复用那个工作树。标准成员提示把共享目录作为阅读、验证或评审用途。 |
| `scratch` | 使用任务独占的私有目录，无需项目 Git checkout。远端 scratch 的文件留在该机器。 |
| SSH 非 `scratch` | 需要 Git。实际使用自己的分支 checkout，哪怕所请求的工作模式为 `shared`。本机保留对应工作树，接收远程提交。 |

默认本机启用、SSH 主机需单独启用，每台机器默认并发 4，设置可调整。成员席位总数上限和机器槽位是两层限制。槽位统计遍历这个项目管理器下各团队的活跃 worker，包含已被预留但尚无任务 ID 的名额，协调者不计入。运行中的成员、创建中的成员以及任务视图判定为 busy 的待输入任务会占槽。 [机器设置][settings-model] · [计算机槽位与队列][slots]

本机候选检查 provider 是否已注册，具体可执行文件能否启动由普通任务确认。SSH 候选先探测远端可执行文件，并跳过被禁用或排除的 provider。队列循环会重新检查放置条件，若宿主或驱动配置变化导致候选不再可用，就退掉申请并通知上级。主机启停和驱动排除用于放置，已有席位的点名唤醒在 `swarm_step` 中主要按任务状态和现有机器并发限制判断。 [需求应用][machine-request] · [计算机槽位与队列][slots] · [放置算法][place] · [调度判定][step]

### 5.3 模型与审批怎样继承

指定模型和思考强度优先使用分工请求，其次使用 Swarm 按 provider 设置的成员默认值。思考强度只有在所选模型的已知配置真正支持该值时才传入。成员和协调者用相同 provider 时复制协调者的审批选项。跨 provider 时，先把协调者是否绕过审批映射到 `Default` / `AllowAll`，再由共享审批规则按用户交互式上限调整新驱动的配置。正常任务请求、项目受信任检查和各驱动权限流仍参与处理。[成员配置与审批][member-config] · [成员工作目录与新任务][member-task] · [宿主项目信任][ops] · [设置页面][settings-ui]

## 6. 消息板调度与团队生命周期

### 6.1 调度循环的执行顺序

`start_swarms` 在项目 `AgentManager` 上只安装一次。调度循环弱引用管理器，发帖可经 `Notify` 提前触发检查，普通超时周期是 800 ms。存在运行态且已有 worker 的团队时扫描。一轮中可并行处理各团队，成员的网络、MCP 和 Git 操作在状态判定产生动作后执行。800 ms 是等待周期，实际任务投递还受 SSH、Git 和驱动响应耗时影响。 [调度循环][ticker] · [每团队分派][tick-actions]

1. **尝试启动排队成员**。先处理未拿到槽位的首次启动，再看已经有任务的成员是否结束或需要新回合。团队为 `stopped` 时不会从队列启动。 [排队启动][slots]
2. **观察回合转换**。读取成员任务状态再进入团队状态判断。忙变闲时判断是否要拉远端提交、报告 `[error]` 或 `[silent]`。报告先发帖，下一轮检查再根据这些帖唤醒接收者。新检测到用户手动开的回合会使用免静默追问标记。 [调度判定][step]
3. **选择符合条件的唤醒**。对不忙、未归档、未限额的成员，找第一条满足 `seq > max(readSeq, wokenSeq)`、不是自己发的、且寻址到该成员的帖子。`@name`、`@all` 和 `@组名` 都有对应匹配。工作成员还要服从所在机器的并发槽限制，协调者不参与该槽计数。 [寻址与游标][mentions] · [调度判定][step]
4. **先推进游标，再投递**。从地址相关的未读帖构造 `[Swarm]` 提示，记录 `wokenSeq = head`，当前批次全部能放进来时推进 `readSeq`。同一个 tick 可为多个目标发出 Wake，对应的普通宿主 `prompt` 开始或排入它们各自的回合。若投递返回错误，只在该席位 `wokenSeq` 仍等于本次 `wakeHead` 时恢复旧游标和观察状态，下一轮可重试。 [调度判定][step] · [实际投递与游标回退][wake-delivery]
5. **收集后再唤醒远程同事**。有待唤醒者时先尝试拉取所有相关远端成员提交，再为各被唤醒的远端成员推送团队分支，然后投递新的提示词。没有唤醒时，仅处理刚完成回合触发的 Pull。同步失败会记录警告，当前实现仍可能继续投递，不应把已发消息视为 Git 已同步的证明。 [实际投递][tick-actions] · [推送到成员][wake-delivery] · [拉取成员分支][pull-members]

### 6.2 一个可逐步检查的例子

| 序号和动作 | 团队状态变化 |
| --- | --- |
| `#1`，协调者向 `@api` 发分工 | 登记成员，设 `briefSeq = readSeq = wokenSeq = 1`。成员拿到自己的首轮 brief，调度器不会用同一帖子再开一轮。 |
| `#2`，`api` 向 `@coordinator` 汇报 | 记录 `api.postSeq = 2`。协调者闲置时可被唤醒。若 `api` 回合正常结束，`postSeq` 已经超过回合起点，宿主不会为这一轮再补 `[silent]`。 |
| `#3`，协调者向 `@api` 发验证请求 | 如果 `api` 已闲置且本机有槽位，本次 Wake 记录 `wokenSeq = 3`，并把新帖带入后续的成员回合。 |
| `#3` 的投递失败 | 宿主使用 `wakeHead = 3` 检测是否还是同一轮调度。没有后来唤醒覆盖时恢复之前的位置，从而允许再次投递 `#3`。 |
| 班次内无新消息 | 仅重复检查不会重复唤醒同一批帖子。新的 `@api` 或 `@all` 满足游标条件时才重新分配一个回合。 |

`read_board` 获取的是整块板上的后续帖。自动点名提示则优先携带发给目标的未读帖。成员可查看团队内部共享信息，但是否自动启动下一轮由寻址、任务状态和机器容量共同决定。 [读板工具][board-tools] · [成员初次启动][enqueue] · [调度判定][step] · [唤醒测试][scheduler-tests]

### 6.3 停止、等待、结束与再次运行

- **出错与静默**。worker 从忙到闲后，`Failed` 或 `Limited` 会向直属上级生成 `[error]`，依据任务更新时间避免对同一次错误反复发帖。正常变为 `Ready`、当前回合没有发新帖、且该回合没有免静默标记时，宿主补 `[silent]`。只由 `@all` 唤醒、手动在成员会话中开始的回合以及用户停止的回合可免除自动静默追问。 [状态转换与异常帖][step] · [停止实现][stop-resume]
- **全员暂时空闲**。没有忙成员、待启动席位或待唤醒动作，连续两次检查处于空闲时，如果协调者还有未读讨论，按消息板进度唤醒协调者处理。如果没有可投递的讨论但还有可以推进的工作项，生成 `[stall]` 帖。宿主用最近工作项修订或上一条 stall 事件限制重复提醒。无可指向某个成员的 `blocked` 工作项不会单凭存在触发该提醒。 [空闲检查][step] · [stall 条件][finish-logic]
- **完成**。显式路径是协调者发一条以 `[done]` 开头且没有点名的普通帖。自动路径要求团队至少有一个 worker、协调者和所有 worker 都 `Ready` 且不忙、协调者读完其他人的帖子，并且没有排队的唤醒或待写 stall。显式完成可以早于个别 worker 结束，前端在这段时间仍可把任务显示为运行。已完成团队若出现非系统作者的新发帖，可以重新进入 `running`。 [发帖状态更新][post] · [完成判定][finish-logic] · [列表显示状态][swarm-ui]
- **停止整个团队**。界面标为「全部停止」，后端先保存 `stopped`，屏蔽自动分派，把已观察到的忙回合标为免静默反馈，然后遍历 `workers()` 取消成员轮次。`workers()` 不含 `coordinator`。恢复将 `stopped` 改回 `running` 并唤醒调度循环，队列、过去的帖子和游标继续保留。 [界面控制][panel] · [worker 过滤][types] · [停止和恢复][stop-resume]
- **移除、删除与换模型**。移除一个成员会递归移除其助手，写入移除消息和 `removedSeq`，取消它们的回合，但保留 IDE 任务和分支。删除成员任务时同步处理席位。删除协调者任务时团队存储被移除，并发 `SwarmRemoved`。更换 provider 走普通任务接手，用带目标配置的消息继续同一个 IDE 任务。同 provider 切模型则走 `set_config`，切换另一个正在忙的成员会被拒绝。 [成员移除][remove-member] · [删除关联处理][forget] · [换模型及接手][switch-model]

## 7. SSH 执行、Git 同步和成员迁移

### 7.1 SSH 主机怎样被接入

`ide-host` 从 `Tools › SSH Configurations` 和 `Agents › Swarm` 取实时配置，构造 `SshMachines`，由共享 `SshManager` 获取连接。CLI 检测尝试远端 login shell 或 interactive shell，并缓存检测结果。此版本的单次连接等待上限为 20 秒，不可达结果缓存 60 秒，显式探测或迁移动作有重试入口。机器筛选考虑启用、允许的 provider 及远端可执行文件。Copilot 原生驱动不参加这里的 SSH 放置。 [宿主装配][host-machines] · [SSH 连接和缓存][ssh-connection] · [检测和候选筛选][slots] · [检查远端 CLI][machine-ops]

`Machines::launch` 以 SSH 会话启动 CLI，将 stdio 包装成任务引擎使用的 `Peer`。对端执行的工作目录保存在任务 `remote.cwd`，IDE 仍以本地工作树 `cwd` 承载本地 Git 视图和一些任务元数据。远端 CLI 与私有 MCP 的数据流是两条路径：CLI 消息经 SSH stdio 返回，协作工具经远端回环端口的反向转发访问本地 Swarm 服务。 [机器接口与远端 Peer][machines] · [远端 CLI 和隧道][ssh-launch] · [普通任务的远端 checkout][task-remote] · [私有 MCP][private-mcp]

### 7.2 本地和远端如何交换提交

```text
本地：项目所属 Git 仓库
  └─ 受管理的成员 worktree，持有 agent/<branch>
          │ Git bundle / 已存在对象时更新 ref
          ▼
远端：~/.openidea/swarm/<repo-key>/
  ├─ repo/                拥有 refs/swarm/heads/*
  ├─ work/<branch>/        成员实际执行的目录
  └─ tmp/                  临时传输文件
          │ 成员回合完成后拉取已提交的分支
          ▼
本地：更新该成员的镜像 worktree，协调者可再检查或集成
```

| 路径 | 具体实现 | 边界 |
| --- | --- | --- |
| 本地 → 远端 | 为每个仓库管理远端专用 `repo`。比较远端 `refs/swarm/heads/*` 与本地参照，缺少对象时创建和传输 Git bundle，已有对象时只更新 ref。可借用已配置且合适的远端 Git 检出的对象存储，借用失败时回退普通 bundle。浅仓库有单独的边界同步路径。 | 初始化和推送用按机器串行的锁，共享仓库和成员工作目录仍分开。已有成员目录会重置到同步后的分支顶端。 |
| 远端 → 本地 | 对比远端成员分支与本地 HEAD。不同且存在新提交时，下载远端 bundle，fetch 到对应的本地成员工作树，然后先尝试 fast-forward。失败时使用保留兼容本地工作副本改动的 `reset --keep` 跟随成员分支，无法保持时返回失败。 | 同步的是分支提交。协调者随后是否合并成员分支由团队任务决定。这个拉取动作针对成员镜像工作树，也要留意本地分支在成员运行期间被手动改变的情况。 |
| 清理 | 迁移成功后可尝试移除旧的受管理远端 worktree。远端删除先检查实际目录属于 `~/.openidea/swarm`，再按目录种类清理，worktree 移除会受 Git 对脏工作树的检查。 | 个人预配置的远端 Git 检出可用作对象来源，有自己的路径和生命周期。scratch 迁移不搬运文件，也保留旧 scratch。 |

这些操作发生在指定项目和任务分支上。用户未提交的文件不进入 Git bundle。需要迁移的成果须先成为该分支上的提交。远端 checkout 若建立失败，新建任务的路径会尝试清理刚创建的本地 worktree 和分支。 [远端目录与借用对象][ssh-base] · [推送算法][ssh-push] · [检出与拉取][ssh-sync] · [远端清理][ssh-cleanup] · [任务创建失败清理][task-remote] · [远端集成测试][host-tests]

### 7.3 迁移一个已运行过的成员

1. 校验该角色有效、已分配 IDE 任务且非协调者。先查目标驱动和空闲槽。尝试移往 SSH 时，共享本地目录的成员必须有可迁移的独立分支。scratch 是例外。目标不可用时，在取消当前回合之前返回。 [迁移入口][move]
2. 需要停止时取消当前回合，按约 50 ms 间隔检查是否退出，等待上限 15 秒。超时提示等任务停止后再试，不继续准备目标工作目录。曾在 SSH 运行的成员会先尝试把提交拉回本地。 [停止等待][move-stop] · [拉提交][pull-members]
3. 在目标机恢复同一分支或创建新的 scratch 目录，再更新 `TaskRemote` 并关闭旧 peer。IDE 任务 ID 和主对话历史继续保留，CLI 原 `sessionId` 清空，下一轮使用历史接手上下文建立新会话。 [目标工作目录与成员状态][move] · [任务换机与会话重置][move-task]
4. 更新团队记录的主机和偏好，向成员写一条带 `@name` 的迁移通知，由普通调度规则再启动该成员。迁移时未提交的内容仍在原目录，旧目录清理的错误单独记录。 [迁移后的发帖][move] · [受管理目录清理][ssh-cleanup]

## 8. 界面如何获得状态与操作团队

```md
新任务 / 普通会话  ── 开启 Swarm ──> 协调者会话
                                      │ 打开 Swarm
                                      ▼
Swarm 头部：团队标题、状态、等待批准的成员、全部停止 / 恢复
  [总览]    工作线、工作项、负责人和等待对象
  [消息板]  帖子序号、作者、搜索、收发对象筛选
  [成员]    按状态分组，打开会话、换模型、迁移或移除
  [图]      成员点名的关系、蜂巢视图和历史回放
                                      │
                                      └─> 单个 IDE 任务会话与权限卡
```

1. 项目应用先订阅普通 agent Channel，再通过 `agent_swarm_list` 拉取团队摘要。用户打开 Swarm 时调用 `agent_swarm_get` 获取完整板。总览与协调者会话共享同一板载入 Promise。读取成员会话会从该席位视角显示消息板。 [项目订阅与转发][store-events] · [前端加载][swarm-ui] · [面板][panel]
2. 后端通过普通 `AgentEvent` 推送 `Swarm`、`SwarmPost`、`SwarmRemoved`。前端只有打开过的板才保留帖子缓存，快照读取途中到达的帖子先缓冲，合并时按 `seq` 去重和排序。若团队摘要已经被事件推进，迟到的板快照不会覆盖较新的团队元数据。 [事件定义][events] · [前端合并][swarm-ui] · [快照竞争测试][frontend-tests]
3. 成员状态从普通任务 `AgentStatus`、席位是否 `queued` 或 `removed` 联合推导。协调者本轮已完成但成员仍在工作时，侧栏还可以把团队归到运行组。成员等待批准时，头部按钮将用户导航到那个成员自己的权限卡。系统唤醒提示按 `[Swarm]` 前缀在会话中渲染为通知。 [前端状态派生][swarm-ui] · [待批准入口][panel] · [会话通知][notice-ui]
4. 消息板支持按文本、发帖者和接收者筛选，广播或组点名按发帖发生时的成员范围解释，依靠 `briefSeq` 和 `removedSeq`。关系图根据帖子点名边生成，蜂巢则从历史工作项计算等待关系。回放滑块只展示截至所选位置的状态。 [消息筛选与关系图数据][board-ui] · [图视图][graph] · [工作项回放][work-ui] · [蜂巢视图][hive] · [消息板测试][board-tests]

| 宿主接口 | 作用与权限边界 |
| --- | --- |
| `agent_swarm_list`、`agent_swarm_get`、`agent_swarm_available` | 查当前项目的摘要、完整板与调度器可用状态。 |
| `agent_swarm_stop`、`agent_swarm_remove_member`、`agent_swarm_rename` | 停止自动调度、移除席位或改显示标题，按当前窗口绑定的项目处理。 |
| `agent_swarm_resume`、`agent_swarm_move_member`、`agent_swarm_switch_model` | 恢复可执行工作、迁移成员或变更驱动配置，宿主先要求项目受信任。 |
| `agent_swarm_machines`、`agent_swarm_machine_agents` | 前者列出主机和设置，后者连接主机检查已安装的驱动，因此也要求项目受信任。 |

这些命令是 IDE 用户接口。成员使用的 MCP 工具另有席位权限及工具参数校验，两条入口最终操作同一项目的团队状态。[宿主命令][ops] · [成员工具分派][board-tools] · [活跃席位判断][active-seat]

## 9. OpenAir 接入时可复用什么

| 能力 | OpenAir 当前基础 | 要补齐的契约 |
| --- | --- | --- |
| 一个成员对应一个可操作任务 | `TaskManager` 已能创建、继续、取消和持久化普通 ACP 任务，Webview 已有任务视图及子会话 UI。 | 在独立团队状态中登记协调者和成员。给普通任务增加席位身份与团队事件。权限和对话历史仍由各自任务管理。 |
| 工作目录与结果 | `WorktreeManager` 可创建工作树和应用改动，`ChangeTracker`、`NativeDiffOpener` 提供快照与 Diff。 | 区分成员所属工作目录、工作项负责范围、应用结果和实际 Git 提交。先定义并验证成员工作树清理、共享目录约定与并发写入行为。 |
| 调度和恢复 | `TaskManager` 已有消息队列与任务状态。 | 增加团队消息板、游标、预留槽与自动派发。确认已入队、已启动和已成功处理各自如何记录。按项目持久化，并设计加载后的队列对账和未完成投递恢复。 |
| 协作工具通路 | `AcpClient` 已按协商能力传递外部 MCP 服务器配置。 | OpenIDEA 的 stdio 桥接最终访问本地 HTTP，不能原样用于当前禁止本地 HTTP/WebSocket 监听的 OpenAir。候选方案可先评估真正的 stdio MCP 进程配合受限本机 IPC，或者验证驱动能否通过其他受支持的机制返回宿主协作工具调用。需要分别验证授权、寿命、进程清理和 CLI 兼容性。 |
| 远端成员 | 当前项目的直接 ACP 进程和 Git worktree 可作为本机基线。 | SSH 执行、跨机器文件交换和工具回传需要独立的能力及信任验证。远端搬迁时必须明确哪些是提交、哪些是未提交工作、何时切换会话。 |

本地优先的最小验收链路可定义为：用户建立协调者后，协调者通过已授权通道添加两个普通成员任务，机器容量不足时能排队，点名只在符合游标条件后唤醒，权限请求仍进对应任务，完成或停止后能从磁盘恢复团队和消息板。这个切分便于先验证任务与消息协议，再接入 SSH、Git 分支交换和关系回放。 [OpenAir 贡献指南][oa-guide] · [OpenAir 任务管理器][oa-tasks] · [OpenAir ACP 客户端][oa-acp] · [OpenAir Worktree][oa-worktree] · [OpenAir Webview 协议][oa-web]

### 9.1 源码可对应的验收场景

| 场景 | 判定条件 | 上游依据 |
| --- | --- | --- |
| 新建与普通任务升级 | 新建和升级都只产生一个团队。正在运行的任务优先排队升级，既有可恢复会话重新加载后出现私有 MCP，原 IDE 任务身份保留。 | [升级测试][promote-tests] · [运行中升级][promote-busy-tests] |
| 同队与跨队访问 | 只有当前活跃席位的会话能读写其团队。不能从另一个团队读取该团队的帖子。移除席位或 peer 结束后，旧凭据拒绝读取。 | [私有 MCP 隔离测试][private-tests] |
| 点名与游标 | 直接、广播、编号组点名分别命中。作者自己的帖子不会自动叫醒自己。同一批不重复唤醒，投递失败时能恢复游标再试。 | [调度单元测试][scheduler-tests] · [回退测试][wake-rollback-tests] |
| 槽位、部分成功与停止 | 使用本机优先、指定机器等待和容量释放后的开始顺序。新建失败可移出未启动成员，成功者继续保留。用户停止后不产生 `[silent]` 误报。 | [排队测试][slots-tests] · [停止测试][stop-tests] |
| 已结束、暂停与回放 | 检查协调者显式完成、消息进度满足自动完成、非系统作者重新发帖、版本只提醒一次 stall。回放只折叠所选消息前的工作项与点名关系。 | [完成和提醒测试][scheduler-tests] · [消息图测试][board-tests] |
| SSH 工作树 | 验证从本机分支建立远端 checkout，回收远端新提交并更新本地镜像。本机冲突文件和无法连接的机器要有可检查的错误结果。 | [SSH 集成测试][host-tests] · [回收提交实现][ssh-sync] |
| 列表、快照竞争与会话入口 | 摘要和增量顺序交错时保留最新团队标题、消息排序无重复，成员需要批准时可以打开实际成员的 IDE 对话。前缀命令只作用于开头，取回排队的 Swarm 消息时恢复开关。 | [前端状态测试][frontend-tests] · [会话入口测试][composer-tests] · [面板入口][panel] |

[swarm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs
[types]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L50-L253
[guides]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L337-L462
[mentions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L271-L332
[wake-text]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L465-L490
[finish-logic]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L493-L548
[storage]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L550-L636
[storage-path]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2989-L2992
[ticker]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L691-L715
[post]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L730-L766
[tick-actions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L768-L826
[wake-delivery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L801-L875
[step]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L877-L1064
[create]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1069-L1133
[promote]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1135-L1262
[stop-resume]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1279-L1311
[remove-member]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1351-L1400
[validate]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1414-L1538
[member-config]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1540-L1600
[enqueue]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1602-L1719
[member-task]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1721-L1792
[machine-request]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1806-L1867
[slots]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1870-L1993
[pull-members]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L1995-L2036
[move]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2100-L2195
[move-stop]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2197-L2214
[active-seat]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2219-L2232
[board-tools]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2234-L2413
[switch-model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2415-L2565
[track]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2567-L2604
[forget]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2704-L2723
[place]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2758-L2793
[parse-members]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2807-L2924
[tools]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L2925-L2987
[scheduler-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm.rs#L3043-L3196
[private-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/swarm_mcp.rs
[machines]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/machines.rs
[task-create]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3283-L3308
[task-remote]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3428-L3475
[task-run]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3581-L3605
[prompt-flow]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3959-L4052
[promote-dispatch]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L9423-L9443
[steer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10584-L10612
[move-task]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10150-L10169
[session-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L11561-L11607
[default-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L7468-L7474
[credential]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L1835-L1856
[events]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L1628-L1643
[private-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L16626-L16691
[wake-rollback-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L16868
[slots-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L17081
[stop-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L17312-L17340
[promote-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L18043
[promote-busy-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/tests.rs#L18109
[settings-model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-core/src/settings.rs#L353-L408
[host-start]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L1729-L1758
[host-machines]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L1880-L1892
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4081-L4167
[ssh]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs
[ssh-connection]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L24-L102
[machine-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L124-L143
[ssh-base]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L150-L250
[ssh-push]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L302-L468
[ssh-sync]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L506-L581
[ssh-launch]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L583-L605
[ssh-cleanup]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/swarm_machines.rs#L607-L638
[host-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/tests/integration/swarm_machines.rs
[http-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-mcp/src/server.rs
[stdio-mcp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-mcp/src/stdio.rs#L43-L54
[home]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/HomeEditor.tsx
[frontend-submit]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts#L2150-L2205
[store-events]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts
[session-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionEditor.tsx
[session-composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionComposer.tsx
[notice-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SwarmNotice.tsx
[comparison]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ParallelComparisonEditor.tsx
[panel]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmPanel.tsx
[settings-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmSettingsPage.tsx
[swarm-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarm.ts
[swarm-command]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarm.ts#L265-L277
[work-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarmWork.ts
[board-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarmBoard.ts
[graph]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmGraph.tsx
[hive]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SwarmHive.tsx
[board-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarmBoard.test.ts
[frontend-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/swarm.test.ts
[composer-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/sessionSwarm.test.tsx
[guide]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/docs/zh/guide/agents.mdx#L299-L349
[oa-guide]: ../AGENTS.md
[oa-tasks]: ../src/main/kotlin/com/openair/session/TaskManager.kt
[oa-acp]: ../src/main/kotlin/com/openair/acp/AcpClient.kt
[oa-worktree]: ../src/main/kotlin/com/openair/vcs/WorktreeManager.kt
[oa-web]: ../webview/src/bridge/types.ts
