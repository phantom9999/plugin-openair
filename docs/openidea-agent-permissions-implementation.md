# OpenIDEA 智能体权限与命令审批实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

权限页配置两层行为。新任务审批默认值用于初始化任务配置，命令策略在 Host 收到权限请求后裁决能识别的命令。项目可信状态是另一道边界，用于控制 Host 能执行的项目操作。覆盖范围取决于驱动送到 Host 的事件。[权限页面][page] · [宿主设置][settings] · [项目钩子][hook]

## 1. 设置、作用域和生效时点

| 项目 | 作用域 | 持久化和读取 |
| --- | --- | --- |
| 新任务审批方式 | 全局 | `agents.newTaskApprovals` 供新任务选择相应模式。Rust 默认定义为 `Bypass`，可用选项受智能体配置约束 |
| 允许命令 | 全局 | `agentSecurity.allowedCommands`，默认空。空列表不提供基于命令的自动通过 |
| 屏蔽命令 | 全局与项目 | 项目只能追加屏蔽规则。项目层读取失败时停用编辑并提供重试 |
| 当前会话权限模式 | 单任务 | 从任务 `config` 判定，修改起始默认值和修改已有任务用不同入口 |

项目安全钩子在决策时读有效设置。页面提醒跳过审批可能使规则失去覆盖。对于已经由驱动发到 Host 的请求，代码仍先求命令策略，再考虑会话自动审批。[设置作用域][page] · [项目规则读取][project] · [请求流程][ask]

## 2. 从权限请求到答复

1. `session/request_permission` 分派到任务的 `ask_permission`。先拒绝失效 epoch、已丢弃对话或优化提示词期间不应出现的请求，随后解析工具、选项、结构化问答以及请求是否扩大访问范围。
2. 并行对比评审任务的权限请求直接选择拒绝项或取消，并记入会话。普通任务在能抽取命令时执行策略。屏蔽命中先选拒绝项，没有拒绝项则返回取消。
3. 允许命令只为非显式、且不扩大访问范围的请求选择适合的 allow。会话 bypass 分支要求没有挂起取消、不是显式询问、没有结构化问题且存在 `allow_once`。
4. 还需用户确认时，任务创建 PendingRequest 和等待答复的通道，持久化时间线并切到 `NeedsInput`。前端用请求 ID 回答，Host 将选择转成协议 outcome。会话释放、停止或子代理关闭时，等待方需要退出。
5. 问答和 elicitation 另保留题目、字段、解决状态或 URL，答复序列化按原请求形状处理。可关联的等待时长可回填到工具条目，供[可观测性](openidea-agent-observability.md)使用。

[权限等待和结果][ask] · [会话命令][host] · [结构化表单][forms] · [ACP 分派][rpc]

## 3. 策略边界与 OpenAir 接入

`security.rs` 检查完整命令和子命令。屏蔽支持 glob 和规范化匹配，允许项以完整命令或词边界匹配，并要求命令链各段各自通过。命令替换、重定向、子 shell、前置环境赋值或解析不确定的链路回落到询问。这里能裁决的是传给 Host 的权限请求。[实现和回归用例][security]

可用 OpenAir [TaskManager](../src/main/kotlin/com/openair/session/TaskManager.kt) 的现有 pending 机制接策略，按端提供的选项 ID 回复。验证屏蔽优先、项目规则追加、未知命令保留询问、显式问题仍交互，以及重复答复和进程关闭后清理。默认值沿用 OpenAir 当前产品语义。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[page]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPolicyPage.tsx
[settings]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-core/src/settings.rs#L178-L279
[hook]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L1753-L1770
[project]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/project.rs#L154-L190
[ask]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L12676-L12878
[host]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L678-L795
[forms]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/elicitation.rs
[rpc]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L13360-L13406
[security]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/security.rs#L533-L720
