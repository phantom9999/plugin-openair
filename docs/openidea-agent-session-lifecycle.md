# OpenIDEA 任务运行、会话历史与恢复实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

一个任务有 IDE 自己的 task ID，可以在 CLI 尚未启动时就创建。CLI 返回的 session ID 标识其私有对话，进程或 peer 则是可回收的运行资源。主时间线、子代理时间线、队列和项目工作目录分别保留。这些身份分离使任务能在标签页间打开、重连同一个会话、导入外部历史或从已有历史分叉。[任务模型][model] · [持久化记录][task-file]

## 1. 创建与发送

新任务页将 prompt、项目根、执行模式、基线分支、智能体和配置选择组装为 `NewAgentTask`。运行模式决定 cwd。Local 以目标项目检出为基础，Worktree 创建独立检出，也可以复用校验有效的工作树。Host 校验目标路径和项目可信状态，再持久化初始任务并按需开始执行。仅创建空任务时可等第一条消息再打开 CLI。[新任务页][home] · [前端组装][start] · [Host 提交入口][create-op] · [引擎创建][create]

| 当前状态或用户操作 | Host 动作 |
| --- | --- |
| 空闲发送 | ① 验证任务和 cwd，清理空 prompt；② 在状态锁下抢占 busy 并放入 pending；③ 丢给异步运行器创建或恢复 peer、写入用户条目、发出 prompt |
| 忙时普通提交 | 添加带独立 ID 的 `AgentQueued`，保存已选执行目标、附件、资源和可能的定时 provenance |
| 立即发送且支持 steer | 优先交给运行中的会话。steer 消息在同一轮中显示，保留原回合语义 |
| 立即发送但不支持 steer | 把消息放在队首，标记 `send_now`，仍有该条队列项时请求结束当前轮，再用同一个顺序从队首接续 |
| 编辑队列 / 发送选中项 | 以队列项 ID 抽取或提前处理。普通编辑回到草稿；发送变体保持其他排队项 |
| 停止 / 等待输入 | 停止可针对主任务或子代理；等待权限、问答和后台工作分别用状态模型表示。取消与失败在 UI 和历史中保持可区分 |

[发送状态机][prompt] · [steer][steer] · [队列和停止][queue] · [权限与问答](openidea-agent-permissions-implementation.md)

## 2. 把流式事件组织成历史和界面

驱动适配器把 ACP 或原生事件归一后交给 `Conversation` / `Timeline`。消息 delta 合并到相应条目，工具状态按 ID 更新，子代理按会话 ID 路由到各自时间线。Host 通过 `agent_subscribe` 给前端任务快照和增量事件，前端把 `task`、`entries` 与修订分开更新。打开长历史时先加载尾部再取更早分页。索引页起点用于定位会话事件，不能把分页内数组下标直接当作完整历史的绝对位置。[对话归约][conversation] · [工具与消息事件][timeline] · [订阅契约][subscribe] · [前端 reducer][reducer] · [历史分页][history]

会话正文从条目构建回合和行。用户消息成为导航锚点。计划、思考、工具输出、子代理、后台工作和权限卡采用各自的渲染器。搜索和 TurnRail 在同一行模型上定位。自动跟随在用户滚出底部时停止，切换会话或跳到特定条目也走独立滚动逻辑。选项会影响展开和显示，用量和工具事实仍由底层事件提供。[行模型][rows] · [Stream][stream] · [跟随逻辑][follow] · [轮次导航][rail]

## 3. 磁盘、恢复、外部导入和分叉

- **持久化。** 主任务 JSON 按任务 ID 写入，包含会话 ID、已选择配置、主历史及相关快照信息。仅子代理进度变更可走 sidecar，完整写入成功后清理旧 sidecar。保存合并短时间内的更新，序列化和 I/O 避免长时间持有任务状态锁。文件锁使旧写入排队并防止任务删除后被写回。同目录临时文件写入后重命名。临时任务不保存。
- **释放与恢复。** 空闲可恢复会话释放 peer 但保留 session ID，下一轮按驱动能力走 load/resume，必要时用历史交接。中断记录保存最近工作和等待原因。网络重试、项目重开策略和显式继续是不同触发器。对于挂着用户确认的任务，不因自动恢复而跳过确认。
- **导入外部会话。** 发现列表提供可用提供方和范围，导入把 CLI 会话映射到 IDE 任务，同时保留外部 cwd 和会话 ID。历史可在打开任务时懒加载。刷新已导入任务会重新读取历史，Host 对可刷新状态和历史延伸做限制。外部会话列表或历史读取能力受适配器支持约束。
- **分叉、重试与回滚。** 分叉创建另一个 task，按指定轮次截取历史，视能力走原生 fork 或日后构建交接。编辑旧消息和重新生成会选择截断点并重放提示。回滚按保留轮数计算删除区间，文件回滚是显式参数且依赖快照。历史截断还会清理不再归属的子代理。
- **切换智能体。** 下一条 prompt 可指定不同智能体。适用时基于会话已有信息构建交接并更新任务的当前智能体和之前阶段。已有对话、工具和权限记录仍归属历史阶段。

[保存和 sidecar][save] · [原子文件写入][atomic] · [释放][idle] · [中断恢复][resume] · [外部历史][external] · [导入和刷新][import] · [分叉与回滚][fork] · [交接实现][handoff]

## 4. OpenAir 接入与验证

OpenAir 已有 [TaskManager](../src/main/kotlin/com/openair/session/TaskManager.kt)、[TimelineReducer](../src/main/kotlin/com/openair/session/TimelineReducer.kt) 和 [TaskStore](../src/main/kotlin/com/openair/session/TaskStore.kt)。可把进程的活跃生命周期和任务的持久状态分开验证。关键场景包括流式完成与立即发送竞态、未知历史分页边界、切换标签保留草稿、释放后恢复、导入但未读取历史、回滚带有嵌套子代理，以及目录变化或 provider 不支持 load/fork 时的降级。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs
[task-file]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L1117-L1192
[home]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/HomeEditor.tsx
[start]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts#L2150-L2225
[create-op]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1028-L1084
[create]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3285-L3612
[prompt]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3929-L4047
[steer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10584-L10671
[queue]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1081-L1143
[conversation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/conversation.rs
[timeline]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/timeline.rs
[subscribe]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L36-L70
[reducer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/store.ts#L990-L1059
[history]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/historyPage.ts
[rows]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/conversationRows.ts
[stream]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/Stream.tsx
[follow]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/streamFollow.ts
[rail]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/TurnRail.tsx
[save]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L8848-L8988
[atomic]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L15362-L15405
[idle]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10145-L10263
[resume]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L4867-L5020
[external]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/external.rs
[import]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L2855-L3170
[fork]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L4332-L4700
[handoff]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/handoff.rs
