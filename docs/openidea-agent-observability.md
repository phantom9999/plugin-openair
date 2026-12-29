# OpenIDEA 智能体「可观测性」实现分析

本文分析 OpenIDEA 在 [`4a2d2164fb300cf03887681357ce5b5ee038f727`][revision] 的实现，与 [智能体功能综述](openidea-agent-implementation-overview.md)、[智能体设置页](openidea-agent-settings.md) 使用同一源码版本。结论来自静态源码和现有测试用例。文中的时间与 token 示例用于解释算法。

## 1. 功能的实现模型

OpenIDEA 把可观测性实现为一套**基于会话历史、IDE MCP 服务端记录和资源目录生成的本地报表**。会话时间线解释智能体做了什么，IDE MCP 服务端补充它实际处理过哪些请求，当前资源目录提供「配置了什么」。将三者关联后，报表就能分别回答某项资源是否附加、是否有使用证据、归属哪个插件、耗时多久，以及它在多个任务中是否一直闲置。OpenTelemetry 导出发生在用户发起操作时，从报表重新生成 spans。[快照结构][snapshot] · [单会话聚合][report] · [导出入口][export-op]

```mermaid
flowchart LR
    Agent[原生适配器或 ACP] --> Timeline[主会话和子代理时间线]
    Mcp[OpenIDEA MCP 工具执行] --> Ledger[任务内 IDE MCP 调用账本]
    Startup[新会话启动] --> Memories[启动时指令资源 ID]
    Timeline --> Snapshot[任务快照]
    Ledger --> Snapshot
    Memories --> Snapshot
    Config[有效配置和资源发现] --> Catalog[当前资源目录]
    Timeline --> Ambient[会话头和输入区计数]
    Snapshot --> Report[单任务归因和报表]
    Catalog --> Report
    Report --> Inspector[Session Usage & Trace]
    Report -->|启用索引| Index[项目级每任务摘要 JSONL]
    Report -->|关闭索引时在内存聚合| Workspace[工作区报表]
    Index --> Workspace[工作区报表]
    Report --> Otlp[按需生成 OTLP JSON]
    Otlp --> Clipboard[复制到剪贴板]
    Otlp --> Collector[手动推送到 Collector]
```

## 2. 界面入口与请求时机

| 入口 | 展示或操作 | 数据来源 |
| --- | --- | --- |
| 会话头部和输入区 | 头部用量按钮的提示显示调用、MCP、Skill、Memory 计数。输入区的资源选择器显示已识别的使用情况 | `summarizeEntriesUsage` 扫描前端已有的 `AgentEntry[]`，无需发起报表请求。只反映客户端已收到并能识别的事件 |
| `Session Usage & Trace` | 单独的编辑器标签。可切换整会话、某一轮或某个子代理。页签为 Trace、MCP & Tools、Skills、Memory、Plugins | 桌面端调用 `agent_session_observability(task, scope)`。范围、事件条数或修订号、任务更新时间、会话覆盖项和手动刷新均可触发重查 |
| `Agent Observability` | 工作区标签。顶部选择最近 7 天、30 天或全部，以及全部、交互、Swarm 或自动化任务。展示总览、闲置资源、故障与延迟热点、插件影响 | 桌面端调用 `agent_workspace_observability(filter)`。打开页面、修改筛选或成功调整报表中的 MCP/Skill 配置后加载。初始为最近 7 天和全部任务 |
| `Settings › Agents › Observability` | 默认启用本地索引。闲置资源阈值默认 3，输入控件限制在 1–50。可选填 OTLP traces URL，可直接打开工作区报表 | 读写用户级 `agents.observability` |

会话检查器按任务保存当前页签、范围和定位目标。`agents.showUsage` 可直接打开指定轮次和页签。瀑布图点击父会话工具可跳回对应条目，点击子代理相关项可打开该子代理。会话页的资源操作写入该任务的 MCP 或 Skill 覆盖项。工作区页对 MCP 调用对应资源的禁用命令，对 Skill 写入工作区 `slashOnly`，对插件跳转插件设置。浏览器环境有 TypeScript 内存推导和本地 JSON 生成分支，输入只来自前端状态。桌面版的账本匹配、文件索引和 HTTP 推送由 Rust Host 完成。[前端后端分派及 UI 状态][frontend-backend] · [动作注册][actions] · [轻量计数][ambient] · [会话头][header] · [输入区][composer] · [会话检查器][inspector] · [工作区编辑器][workspace-ui] · [设置页][settings-ui]

## 3. 如何采集事实

### 3.1 会话时间线

1. 工具事件进入 `timeline.rs` 后，以工具调用 ID 更新已有的 `AgentEntry::Tool`，保留状态、起止时间、输入输出和结构化归因。完成或失败时补结束时间。部分事件携带 `durationMs`，时间线可据此补起点。权限等待和结果字节数可与后续元数据合并。
2. 优先读取 `/_meta/openidea/attribution`。Codex 对其原生 item 分类，Copilot 根据工具名、参数和事件数据生成归因。归因可指出工具类别、MCP server/tool、Skill 等信息。Claude 相关工具还可用 `/_meta/claudeCode/toolName` 识别完整 MCP 名或 `Skill`。
3. 通用 ACP 或旧会话缺少结构化字段时，尝试解析 `mcp__server__tool`、`Load skill: name` 和符合约束的 `server: tool`。能确定为读、编辑、执行、搜索等的工具归入智能体内建工具，其余保留类别 `Other` 或子代理相关类别。这类猜测标记为 `Inferred`。已持久化但没有归因字段的旧工具在报表归一化时也有回退。
4. Host 从 `AgentManager` 取得快照，复制任务元数据、主时间线、带父 ID 的子代理时间线、IDE MCP 账本和启动指令 ID。报表使用当前已经进入任务状态的历史。对尚未回放的外部导入任务，打开历史的路径另行调用加载逻辑，报表快照本身只读取现有状态。

[事件合并][timeline] · [归因字段及回退][timeline-attribution] · [Codex 翻译器][codex] · [Copilot 翻译器][copilot] · [旧条目归一化][normalize] · [历史加载入口][history] · [快照实现][snapshot]

### 3.2 IDE MCP 的服务端调用账本

MCP 请求携带会话 nonce 时，Host 尝试在打开项目、后台自动化和聊天的管理器中解析调用方。管理器将 nonce 关联到仍可识别的会话和任务。普通 IDE 内建工具与通过 IDE MCP 发布的 WASM 工具在执行路径上采集同一类记录。开始时间用 Unix 毫秒，实际处理时长用单调时钟测量。IDE 确认请求单独计时，请求关闭时将已等待的时长累加到该调用。记录包含工具名、插件归属、成功或失败、结果字节数，以及失败时至多 160 个字符的错误摘要。[调用方查找][caller] · [会话 nonce][nonce] · [内建处理器][mcp-builtins] · [WASM 处理器][mcp-wasm] · [确认等待采集][confirm]

调用记录以 `turn_index = 0` 进入管理器时，由管理器用当时主时间线里非 steer 的用户消息数补轮次。每任务保留最新 1,000 条，并更新任务时间、递增报表修订号、安排延迟持久化。这一账本覆盖经过相应处理器且能归到该任务的请求。早于记录点发生的取消、解析失败或拒绝，以及部分 nonce 专用分流，可以绕开该记录路径。外部 MCP 主要依赖智能体所发的事件。[落账与上限][ledger] · [nonce 专用分流][mcp-route]

### 3.3 两份观测怎样合并为一次调用

`build_session_report` 先把时间线工具转成 `NormalizedCall`，再仅对 `openidea` MCP 调用与服务端账本做一对一匹配。

1. 候选必须未被使用、工具名相同，而且轮次相同或账本轮次为 0。
2. 有可比较的开始时间时，取偏差最小且不超过 30 秒的记录。同偏差按原记录顺序。缺少可用时间时偏差按 0 处理。这是逐条匹配，遇到重叠的同名调用仍依赖时间线质量。
3. 命中后标记 `server_verified` 和 `Observed`，取两边更大的时长、等待和结果字节数，用账本插件身份覆盖较弱的目录归因，并填补缺失错误。匹配后的状态沿用时间线状态。
4. 已落账但没有匹配条目的调用生成 `ide-mcp:<index>` 补入报表，成功或失败由账本决定。这种合成调用没有可跳转的原始会话条目，也没有可精确归属的子代理 ID。

例如同一轮中两次 `openidea: read_file` 分别在 100 ms 和 600 ms 开始，即使第二次先完成、账本先写入第二次，也会按最接近的开始时间配对。若两条时间线记录都缺少时间，只能按候选顺序配对。该机制说明 `Observed` 和 `server_verified` 有不同含义。前者可以来自适配器字段或已知资源文件的读写证据，后者说明 IDE MCP 的服务端账本参与了这次调用归因。[对账代码][reconcile] · [乱序与脱敏测试][edge-test]

## 4. 做归因时怎样判断资源有没有被用过

Host 先建立 `ObservabilityCatalog`。它取得有效 MCP 列表和当前窗口可用的 IDE MCP 工具数，发现 Skill、Memory 和 Agent Bundle，并建立 IDE WASM 插件与其导出的 MCP 工具映射。目录按项目短期缓存 15 秒，复用条件包括目录 generation 一致。配置或资源变更触发 generation 失效。目录构建期间若 generation 已变，就不发布该次构建到缓存。报表因此把历史事实和**当前**有效目录一起看。历史用过的已禁用资源可以通过调用证据继续出现，历史上究竟附加过哪些资源仍受当前目录和任务覆盖项影响。[目录发现及缓存][catalog] · [会话 MCP 汇总][mcp-rollup]

| 资源 | 使用证据 | 解释与限制 |
| --- | --- | --- |
| IDE MCP 与外部 MCP | 归一化调用按 server/tool 汇总。IDE MCP 另显示服务端验证量 | 外部 MCP 先取工作区配置，用不区分大小写的名称覆盖用户配置，再判断 provider、配置和任务覆盖项。CLI 自身配置的 MCP 若仅在调用轨迹出现，仍会生成服务器行 |
| 智能体内建工具 | 按归一后的 `read`、`edit`、`shell` 等名称聚合 | 智能体自带工具与走 `openidea` MCP 的 IDE Core 工具分别统计。工具行可保留调用、失败、均值、p95、确认等待、结果字节和最近错误 |
| Skills | 原生 Skill 工具、读取目录里登记的 `SKILL.md`、用户提示开头且命中目录的 `/名字` 或 `$名字` | 同一轮已从工具或文件识别到同一 Skill 时，Skill 明细不重复计算提示触发。轮次的轻量计数另行累计，和去重后的明细可能有差异。任务的 `Auto`、`SlashOnly`、`Off` 覆盖项决定当前附加状态 |
| Memory 与 Rules | 已登记文件路径命中时计读取或写入。路径能结合任务 cwd 解析相对路径并匹配目录 | 新会话创建时记录存在的指令文件 ID。适用 provider 的指令命中启动快照且无读写证据时为 `LoadedOnly`。旧会话缺少快照时保持未知。`LoadedOnly` 表示启动资源被记录，不能单靠它核实 CLI 实际消费了多少上下文 |
| 插件 | 汇总归于同一个插件的 MCP、Skill 和 Memory 操作 | 区分 Agent Bundle、IDE WASM 和 IDE Core。显式服务端插件身份优先于根据当前工具目录推断的身份。IDE Core 可以参加插件影响统计 |

底层用两组字段表达上述信息。`state` 表示 `Invoked`、`LoadedOnly` 或 `Unused`。`confidence` 表示 `Observed`、`Inferred` 或 `LoadedOnly`。前端会把当前范围内没有使用证据的记录显示为 `Unused`。某轮显示 `Unused`，只说明该轮没有观察到事件。服务端没有为所有资源提供统一的历史附加记录。[工具聚合][tool-agg] · [路径和工具归一化][normalize] · [Skill 汇总][skill-rollup] · [启动指令捕获][startup] · [Memory 和插件汇总][memory-plugin] · [状态标签][inspector]

## 5. 轮次、子代理、耗时和 token 口径

### 5.1 范围与瀑布图

主时间线每遇到一条 `steered = false` 的用户消息，轮次从 1 递增。消息上的发送和结束时间提供轮次的墙钟边界。追加给进行中会话的 steer 消息沿用当前轮次。子代理按对话父链回溯到主时间线中仍存活的子代理卡片，归到最初派生的父轮次。回滚后失去锚点的子树不会混入报表。

整会话包含所有归属明确的调用。单轮包含该轮的主会话调用与归到该轮的子代理调用。某个子代理的范围使用精确 ID，需另选其后代才能查看后代的工具。`turns` 和子代理选择所用的数据保留在报表中，先计算轮次快照再应用范围过滤。

瀑布图以选中范围的时间基准计算偏移。它生成估算的模型阶段和工具、MCP、Skill、Memory 轨迹。子代理内部已有轨迹时，可从对应工具行进入该子代理。只有子代理卡片而无内部轨迹时，用一个 envelope 表示它。有时间戳的调用可在图上重叠，缺少时间戳的调用用当前运行偏移补位，最终按偏移和层级排序。[轮次及子代理归属][report] · [过滤与统计][scope] · [瀑布图][waterfall] · [跳转][trace-ui]

### 5.2 三种耗时

| 指标 | 计算方式 |
| --- | --- |
| 轮次时长 | 优先使用结束时间减发送时间。无可用时长时用已知工具占用时间兜底 |
| 工具耗时和确认等待 | `tool_ms` 是每次调用的时长扣掉等待后再求和，扣减下限为零。`permission_wait_ms` 单独累计。并行调用的累计值可以超过轮次墙钟时间 |
| 模型阶段估算 | 将已知工具区间裁剪到该轮边界后取并集，用轮次时长减去并集。没有区间时回退到工具与等待累计值。这一残差也会包含调度和网络等待等未分解时间 |

假设一轮历时 10 秒，工具 A 占用第 1–5 秒，其中 1 秒在等确认，工具 B 占用第 3–7 秒且无等待。工具耗时累计为 7 秒，确认等待为 1 秒，工具占用的墙钟并集是第 1–7 秒，共 6 秒，模型阶段估算为 4 秒。整会话时长求和各轮时长，轮之间的闲置时间不单独入账。子代理范围则取其卡片时长和该范围内「工具耗时加等待」的较大者，并用差值作为模型阶段估算。[轮次时长算法][turn-time] · [各范围 KPI][kpis]

### 5.3 三类 token 数字

| 指标 | 来源和用途 |
| --- | --- |
| 轮次输入、缓存、输出 | 智能体提供的 `AgentTokens`。结束响应可写入整轮数据，原生 token 增量可累加到轮。整会话只汇总有计数的轮次。活跃且未结束的最后一轮暂不计入 `missingTurns`。没有任何可用计数时，报表把总量留空。子代理没有从总量中拆分出的独立计数 |
| 当前上下文 used / size 与费用 | 读取任务维护的 usage 数据，来自 `usage_update` 等适配器事件。检查器据此展示上下文占用与可用费用字段。上下文 used 表示当前窗口占用，轮次 input 是另一个口径 |
| 资源附加开销估算 | MCP 每个工具按 200 token。已配置的外部 MCP 按 `max(已观测工具种数, 8)`；只从 CLI 轨迹发现的 MCP 用已观测工具种数；IDE MCP 用当前可用工具数与观测工具种数取大。Auto Skill 描述按 120 token，Slash-only 和 Off 为 0。Memory 显示目录提供的近似 token。闲置 MCP 开销是已启用而未调用的服务器估算值之和 |

估算适合比较配置和清理优先级。provider 可能按需暴露工具、压缩历史或者对前缀使用缓存，报表没有测量某个 MCP 实际增加了多少账单。[轮次 token 写入][token-end] · [增量 token][token-delta] · [上下文采样][turn-stats] · [估算常量][estimates] · [检查器用量显示][inspector] · [KPI 汇总][kpis]

## 6. 工作区如何聚合而不反复读全量历史

### 6.1 JSONL 是可重建的摘要索引

工作区请求按项目取得锁，读取轻量任务头并复用 `<agent store dir>/observability-index.jsonl`。每行是一份任务摘要，含任务类别和时间、调用和失败计数、MCP/工具/Skill/插件聚合。索引省略原始会话和瀑布图，也不存候选资源的完整内容。索引在请求工作区报表时生成，单会话详情和 OTLP 导出直接从任务状态重新构建。[索引结构][index-row] · [工作区请求][workspace-op] · [导出入口][export-op]

1. 内存还缓存解析后的索引，比较文件长度与修改时间决定是否重读。JSONL 的无效行被跳过，同一任务的最后一行生效。
2. 任务索引有效需满足四个条件：内存修订号已确认、`updated_ms` 差值小于 1 ms、目录指纹相同、任务覆盖项指纹相同。覆盖项指纹包括 provider、MCP/Skill overrides。目录指纹包含 MCP 适用范围与启用状态、Skill 模式与路径、Memory 标识、插件和 IDE MCP 状态等。
3. 仅克隆陈旧任务的详细快照并更新其整会话摘要。任务既不在内存、也无对应任务 JSON 时，移除其旧行。索引写到同目录临时文件，经 `flush`、`sync_all` 后原子重命名。只有写入成功才确认同一任务实例的已捕获修订号，后来发生的时间线或账本更新仍会令索引陈旧。
4. 禁用索引后，工作区请求在内存中重新计算摘要，跳过索引读写与修订确认。该开关本身不清除已有索引文件，任务级报表和服务端账本也有各自的路径。

[指纹算法][fingerprints] · [文件读写][index-io] · [修订获取与确认][index-revs] · [工作区读取和写入顺序][workspace-op]

### 6.2 筛选与三张主要报表

时间范围用任务的 `updated_ms` 与当前时间比较，筛选后使用每个任务的整会话摘要。举例来说，三个月前创建的任务今天新增一轮，可能连同旧轮次一起计入最近 7 天。任务类别由任务元数据判断，优先自动化，其次 Swarm，其余为交互任务。工作区把 Swarm 作为一种任务分类，粒度仍是一条任务摘要。工作区请求先刷新陈旧摘要，再用筛选条件聚合。[任务分类][task-kind] · [工作区聚合][workspace-rollup]

| 报表 | 计算方式 |
| --- | --- |
| 闲置资源 `Dead-Weight` | 候选是已启用的外部 MCP、Auto Skill、已启用的非 Core 插件。对当前筛选内每个候选统计附加任务数和其中有调用的任务数。附加达到阈值且其中零调用才展示。MCP 和 Skill 按规范化名称聚合，插件按生态和 ID 聚合 |
| 故障与延迟热点 `Hotspots` | MCP 按服务器和工具聚合，智能体内建工具按工具聚合。累计调用数、失败数、总时长和等待。合并每个任务的调用样本后计算 p95，工具每任务最多保留 256 个等距索引样本。旧摘要缺样本时，可用其 p95 作降级样本。排序优先失败数，其次 p95、调用数，最多 20 行 |
| 插件影响 `Plugin Impact` | 按插件生态和 ID 汇总使用过它的任务数、MCP/Skill/Memory 活动次数、失败与耗时。平均耗时用总时长除以插件活动次数。活动占比用插件活动次数除以工作区 `total_calls`。两者统计维度有重叠，各插件百分比合计没有归一到 100% |

默认阈值为 3 时，一个 MCP 若在选中范围内附加到 4 个任务且都没被调用，就进入闲置表。有一个附加任务调用过它便会退出。活动归因不足也可能产生闲置候选。`reclaimable_schema_tokens` 将候选的估算值直接相加，Bundle 的估算可能与其附带的 MCP 或 Skill 同时出现，因此不能用这一数字预测停用操作的净收益。[闲置判定和插件汇总][workspace-rollup] · [样本与分位算法][tool-agg] · [p95 回归测试][p95-test]

## 7. OTLP 导出、手动推送和字段边界

### 7.1 用户操作和导出范围

- 会话检查器调用 `exportOtel(task.id, false)`，将该任务的**整会话** OTLP JSON 复制到剪贴板，即使当前选的是某一轮或子代理。
- 工作区调用 `exportOtel(null, pushOtlp)`，Host 按更新时间选择项目中最近的最多 50 个任务。工作区此时的时间和类别筛选不会传给导出命令。工作区提供复制按钮，配置 endpoint 后还提供手动推送；推送操作收到结果后也尝试复制 JSON。
- 复制和推送都经过项目可信检查。读取报表的两个命令允许在受限模式使用。`enabled`、阈值、endpoint 和 headers 只从用户级设置读取，项目级 `.openidea/settings.toml` 无法替换 Collector 地址。endpoint 默认为空，配置了地址也需要显式执行推送。

[会话复制][inspector-export] · [工作区导出][workspace-ui] · [操作与信任边界][export-op] · [用户级设置][core-settings]

### 7.2 JSON 如何生成

每个任务生成一个 `invoke_agent` 根 span，报表瀑布图转换成它的直接子 span。模型阶段映射为 `chat`，子代理 envelope 映射为 `invoke_agent`，其他轨迹映射为 `execute_tool`。Trace ID 由任务 ID 确定性生成，span ID 由任务和 span 的标识生成。时间用纳秒字符串，起点取第一轮起点，没有时取 0。根 span 的终点按会话 KPI 时长合成，所以它与真实跨轮墙钟跨度可能不同。导出格式是 `resourceSpans → scopeSpans → spans`，服务名为 `openidea-agent`。

| 导出内容 | 边界 |
| --- | --- |
| 根 span | Provider、模型、任务 ID 和**任务标题**，并带调用、失败、闲置 MCP 估算等计数。某些情况下 `gen_ai.usage.input_tokens` 取 `context_used_tokens`，与检查器汇总的逐轮实际 input 口径有区别 |
| 子 span | 轮次、等待时间、规范化工具名、调用标识，以及可用的 MCP server 和插件名。子代理 span 共用任务根父节点，导出树不会复刻本地的嵌套会话树 |
| 保留在本地的数据 | 每轮提示首行的前 120 个字符、文件路径字段、工具原始输入输出、原始工具错误没有作为对应属性输出。失败 span 的 `status.message` 使用固定的 `tool execution failed`。任务标题和工具等名称依然会随 payload 发送，应视为可能有业务含义的元数据 |

导出按序累计 span 的序列化长度，使用 2 MiB 软预算。保留首个根 span，后续超预算时终止生成并返回 `truncated` 和实际 `spanCount`。外层 JSON 和格式化影响最终字节数。该导出以报表为输入，因此只能表达已进入报表的证据和估算。[预算常量][export-limit] · [OTLP 构造器][otlp] · [脱敏测试][edge-test]

### 7.3 推送结果如何返回

Host 通过配置的 HTTP 客户端对 endpoint 发起 `POST`，发送 `application/json`，请求超时 15 秒。可选 `otlpHeaders` 来自用户设置，设置加载和发送前都会过滤或拒绝被判定为敏感的头名，比如 Authorization、Cookie 和含 token、secret、api-key 的名字。该规则按名称判断。HTTP 2xx 表示请求成功，Host 额外解析 `partialSuccess.rejectedSpans` 与 `errorMessage`，拒收数兼容数字和 protobuf JSON 字符串。UI 会区分成功、部分拒收和推送失败。未配置地址、HTTP 错误或网络错误时，Host 仍可返回已生成的导出 JSON 和错误状态。该发送为显式单次请求。[推送和响应解析][push] · [工作区状态提示][workspace-ui]

## 8. 在 OpenAir 中的接入参考

OpenAir 已有 [会话事件与任务模型](../src/main/kotlin/com/openair/session/Models.kt)、[时间线归约](../src/main/kotlin/com/openair/session/TimelineReducer.kt)、[任务存储](../src/main/kotlin/com/openair/session/TaskStore.kt) 和 [JCEF 消息协议](../src/main/kotlin/com/openair/ide/bridge/BridgeProtocol.kt)。现有工具条目包含开始和结束时间，权限和子代理也有各自条目，可以用来构建第一阶段报表。不同 ACP provider 能提供的结构化归因和 token 字段需要逐一确认。

1. **从本地会话范围接入。** 以 Kotlin 中已有任务快照为输入，先支持整会话和轮次，用稳定条目 ID、工具类别、状态、时间和已知的 token 构建只读报表。通过现有 JCEF bridge 请求，在 React 会话中实现入口和瀑布图。历史记录缺字段时显示未知，区分推断归因与 provider 明确回传的信息。
2. **有资源目录后再衡量闲置。** 合并可发现的 MCP、Skill、Memory，明确哪些是在当前任务生效的配置。可以先实现「已观察调用」，等有可靠的附加证据再提供「已附加但未用」。IDE 无法观察到的 provider 内部工具，不应标成服务端验证。确认等待也要建立在可关联、可计时的权限请求上。
3. **聚合和导出复用同一套归因。** 项目级摘要可放到 `PathManager.getSystemPath()/openair/` 的项目存储目录。缓存身份应包含任务修订和资源配置变化。若实现 OTLP，先定义允许导出的字段和明确的范围，保持原始数据在本地。导出可从宿主发起，无需为 JCEF 开 HTTP 或 WebSocket 监听端口。

上游测试覆盖前端轻量计数、轮次 token 缺失、各报表页签和设置入口，也覆盖 Rust 的同名 MCP 乱序配对、嵌套子代理、启动 Memory、跨任务 p95 和 OTLP 脱敏。复用这些场景有助于验证 OpenAir 的统计口径。本文未运行 OpenIDEA 或向 Collector 发请求。[前端测试][ui-tests] · [Rust p95 测试][p95-test] · [Rust 子代理与账本测试][nested-test] · [Rust 边界测试][edge-test]

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[snapshot]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L15915-L15928
[report]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1073-L1344
[export-op]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4399-L4467
[frontend-backend]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/observabilityModel.ts#L1076-L1180
[actions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/index.ts#L615-L653
[ambient]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/observabilityModel.ts#L106-L162
[header]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionHeader.tsx#L225-L234
[composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionComposer.tsx#L1205-L1266
[inspector]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionUsageInspector.tsx#L121-L424
[workspace-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/WorkspaceObservabilityEditor.tsx#L55-L225
[settings-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ObservabilitySettingsPage.tsx#L13-L76
[timeline]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/timeline.rs#L247-L388
[timeline-attribution]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/timeline.rs#L700-L779
[codex]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/native/codex/translate.rs#L693-L776
[copilot]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/native/copilot/translate.rs#L562-L623
[normalize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L2045-L2221
[history]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L2851-L2868
[caller]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1112-L1128
[nonce]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L5572-L5600
[mcp-builtins]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/mcp/mod.rs#L449-L553
[mcp-wasm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/mcp/mod.rs#L561-L649
[confirm]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/mcp/requests.rs#L135-L166
[ledger]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L5611-L5638
[mcp-route]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/mcp/mod.rs#L372-L419
[reconcile]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1345-L1439
[edge-test]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L3865
[catalog]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4173-L4279
[mcp-rollup]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1538-L1658
[tool-agg]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L942-L993
[skill-rollup]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1660-L1748
[startup]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L11389-L11408
[memory-plugin]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1750-L1943
[scope]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1519-L1536
[waterfall]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L2297-L2439
[trace-ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionUsageInspector.tsx#L890-L920
[turn-time]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1442-L1517
[kpis]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1948-L2023
[token-end]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10912-L10926
[token-delta]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L12418-L12431
[turn-stats]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/turn_stats.rs#L1-L52
[estimates]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L23-L28
[index-row]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L611-L636
[task-kind]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L1062-L1070
[workspace-op]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4301-L4397
[fingerprints]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L638-L744
[index-io]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L843-L902
[index-revs]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L5641-L5686
[workspace-rollup]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L2465-L2797
[p95-test]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L3429
[inspector-export]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionUsageInspector.tsx#L208-L226
[core-settings]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-core/src/settings.rs#L322-L346
[export-limit]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L513-L520
[otlp]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L2802-L2957
[push]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L4476-L4534
[ui-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/observability.test.tsx#L189-L433
[nested-test]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/observability.rs#L3675
