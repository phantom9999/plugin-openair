# OpenIDEA 智能体自动化实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

自动化把「计划」「某次运行记录」「真正执行的智能体任务」分别建模。计划可在工具窗口的自动化页管理，会话输入区还有「稍后发送」和「循环发送」。两者共用 Host 调度器与持久化状态，派发目标不同。[自动化编辑器][editor] · [模型][model] · [Host 接口][ops]

## 1. 两类计划及其生命周期

| 类型 | 数据和目标 | 状态 |
| --- | --- | --- |
| 独立自动化 | `AgentAutomation` 保存 prompt、项目或聊天环境、工作树策略、智能体、审批级别、触发器、连续性及停止条件 | 每次分配 `AutomationRun`，有 occurrence ID、任务 ID、运行状态、时间、未读和工作树相关摘要 |
| 会话计划 | `SessionSchedule` 引用现有任务 ID，携带结构化 prompt、时间或循环间隔、暂停和 claim 信息 | 到期将消息交给现有会话，保留该任务的队列与上下文。一次性发送成功可移除计划，循环按下一期限继续 |
| 导入与导出 | Markdown 和 frontmatter 表示可移植定义 | 导入做解析和校验，然后由用户确定当前 Host 上的实际运行目标；历史运行仍由调度状态管理 |

独立自动化可手动触发，或用每小时、每天、工作日、每周、五字段 Cron、单次时间触发。预设日期时间与 Cron 都经后端校验，按所选时区求下一次时间，预览调用同一套算时逻辑。运行可以新建任务，也可以先找上一任务尝试继续。[触发器和运行结构][model] · [Cron 和预览][cron] · [Markdown 格式][portable] · [保存与触发][save]

## 2. 为什么多个进程不会同时派发一份 occurrence

1. 同一数据目录的自动化状态存放在 `automations/state.json`。调度 owner 持有 `scheduler.lock`。写入事务使用 `state.lock`，在锁中重新加载状态后合并变更。前台项目和可独立运行的后台 Host 可以并存，由 lease 决定谁调度。
2. tick 先检查 lease、睡眠或唤醒就绪状态，并重新处理已离开的 owner 所遗留的 claim。默认 wake settle 10 秒，超过 60 秒的计划按 misfire 处理，可以跳过或者补跑。
3. 筛选启用且已到期的计划，检查次数和到期限制。独立自动化用「计划 ID + 应触发时间」做稳定 occurrence，遇到已存在的 occurrence 或同计划已有 Running/NeedsInput 时不再派发该项。
4. 同一事务内推进 `next_run_ms`、消耗一次性覆盖、记录 claim 或运行项。会话计划也记录 owner 与 occurrence ID。锁释放后才启动任务或者投递消息。后台的耗时工作不会占住磁盘或内存写锁。
5. 进程中止时通过 owner/PID 和 claim 状态识别遗留工作。运行状态有取消、失败等终态。设计保证同一条启动记录在多进程间受控，智能体对工作区或外部系统的副作用并不具备事务级的恰好一次语义。

[状态目录和 lease][state] · [遗留 claim][abandoned] · [tick][tick] · [磁盘事务][transaction]

## 3. 真正派发到哪里

- **独立计划。** 执行前重新验证项目和仓库信任，失去信任时暂停计划并记录失败。根据目标取项目已有 AgentManager、后台项目 manager 或聊天 manager。选择 SameTask 时优先找未归档的上一任务，重用前仍套用当前审批上限。带待发送消息的定时 SameTask 有保护分支，避免抢占现有队列。
- **会话计划。** 使用项目根和任务 ID 找回目标。构造有计划身份的提交，满足条件时走定时入口。任务忙、等待输入或目标不可用时由派发逻辑决定排队、暂停或释放 claim。人工立即运行与定时触发走同一计划状态层。
- **权限和完成。** 无人值守权限分 Default、Assisted、AllowAll，并受交互审批设置和命令策略限制。watcher 从任务状态更新运行记录、未读与通知。对独立 worktree 运行，可按变更和清理配置处理被保留的工作树。
- **二次安排。** 个别明确启用自行安排的计划可以为下一次触发写一次性时间或 prompt。下次 tick 消耗一次性值，常规计划触发器和常规 prompt 保留。

[会话投递][deliver] · [独立任务执行][execute] · [状态回收和清理][watch] · [一次性覆盖][override]

## 4. 设置页和后台宿主

设置页显示 scheduler 所在主机、是否持有调度能力以及下次时间，支持 Pause All。保持最后窗口关闭后的本地 Host、远端 daemon 断连后存活、注册登录服务是三项独立配置。系统服务分别对接 macOS launchd、Linux systemd 用户服务、Windows 启动配置，服务状态从系统实际注册信息回读。防休眠、错过触发策略、干净工作树自动清理与脏工作树数量上限由用户级设置控制。[设置页][settings] · [后台保活][keep] · [系统注册][boot]

## 5. OpenAir 接入与验证

把计划、运行记录和 [AgentTask](../src/main/kotlin/com/openair/session/Models.kt) 分开持久化。用可注入时钟验证时区、唤醒、补跑、重复 tick、lease 切换、项目不受信、会话占用、审批挂起和脏工作树保存。先复用项目内的队列和提示词入口；若要关掉 CLion 仍继续调度，需要额外的后台宿主与生命周期设计。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[editor]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AutomationsEditor.tsx
[settings]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AutomationsSettingsPage.tsx
[model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/automation.rs#L16-L484
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L3347-L3584
[cron]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/automation.rs#L499-L772
[portable]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/automation.rs#L835-L1058
[save]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L693-L878
[state]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L32-L176
[abandoned]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L358-L444
[tick]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1384-L1540
[transaction]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L3094-L3196
[deliver]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1543-L1720
[execute]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1865-L2100
[watch]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L2128-L2393
[override]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L1158-L1243
[keep]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/mod.rs#L278-L335
[boot]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/automations/boot.rs#L152-L432
