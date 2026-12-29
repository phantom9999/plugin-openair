# OpenIDEA 并行对比与评审智能体实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

并行对比先把同一提示词交给多份相互独立的智能体任务，再在一个比较编辑器汇总。每个候选可有不同智能体、模型和配置。可另启评审任务读取候选证据并给出结构化建议。用户是否把某个工作树的文件接收进本地检出仍是独立动作。[入口][home] · [比较 UI][ui] · [请求与返回结构][model]

## 1. 创建批次和隔离

1. 新任务页在对比配置启用时构建目标数组。Host 接收 `NewAgentBatch`，验证数量（最多 8）、非空 prompt、所有候选的 provider 及可选评审目标。批次 prompt 会清除单条消息上的目标配置并关闭 Swarm 标记，由各目标配置决定执行。
2. Worktree 模式先将基准解析为同一个提交，再为每个候选创建独立检出。Local 模式共享 checkout，可复用同一个起始基线，文件修改仍会互相影响；对写代码的比较，独立工作树才能提供可分别评估的文件版本。
3. 准备每个候选容许局部失败。失败以原目标索引和错误返回，成功的目标保存自己的任务 ID、分支、标签、批次 ID、角色、槽位和当前批次可用数量。全部准备失败才返回整体错误。
4. 创建的任务使用常规任务模型分别保存、发送状态和启动。允许空闲创建时，先创建任务再等待输入。并行运行的失败、停止和等待输入各自累积，不需要全组共用一条任务状态。

[Host 创建命令][ops] · [批次准备与保存][batch] · [对比前端转换][ui]

## 2. 比较编辑器的数据

`ParallelComparisonEditor` 用 batch ID 从任务 store 收集候选和评审条目。按候选索引显示侧边或网格，按需加载历史与改动；切换到改动视图选择某个候选的文件，详情保留自己的 task ID。候选会显示输出、阶段、用量和独立的差异统计。用量以已有的 provider 字段为准，不同驱动缺字段时比较基准不同，不能把未知量当成成本优势。[候选卡片][ui] · [分组和统计][compare]

## 3. 评审任务和 scorecard

- **启动条件。** 支持预先选择自动评审，也可以等候选结束后手动选择评审智能体。候选仍运行或需输入时不能启动。Host 用 batch 角色查候选和旧评审，并在相应的 claim 路径消费待评审意图。已有活动评审时返回错误。重新评审将旧完成评审归档。
- **评审输入。** Host 提取原问题、各候选状态、工具验证证据、时间、token 与最后回复。最后回复最多 6,000 字符，独立 Git 工作树的 diff 使用有上限的摘要。共享 checkout 或无 Git 时以回复和工具证据为主，不能从共享文件系统还原独立候选成果。
- **隔离和限制。** 评审是单独的 Judge 角色任务。候选用 worktree 时，评审可以从共享基线创建自己的 worktree。Host 对支持的驱动施加只读配置，并拒绝该任务的上报权限请求。限制还依赖驱动真正支持哪些能力，界面应把结果看作评审建议。
- **结果格式。** 模型被要求输出 `openidea-judge-scorecard` 围栏 JSON。前端解析推荐候选和每个候选的 solution、comparison、validation、codeQuality 以及 test/build/lint 状态，保留后续文本。失败或缺格式时仍可打开评审会话看原始输出。测试状态源于评审整理已有证据，不表示 IDE 自己额外运行了每项命令。

[自动启动][auto] · [评审入口][judge-entry] · [证据和隔离][judge] · [只读审批][permission] · [解析和 UI 测试][compare] [测试][test]

## 4. 采纳候选与 OpenAir 接入

比较视图的 Accept、Undo Accept 和 Swap 委托给工作树写回链路，用户需明确选择。评审结果本身不会改本地代码。写回逻辑见[改动与评审](openidea-agent-changes-review-implementation.md)。

可用 OpenAir 的任务模型增加 batch、role 和 ordinal，在同一工作区中复用各候选会话的流式显示。验证同基线批量创建、单候选创建失败、共享检出下不能归因独立代码、最后一个候选结束才自动评审、评分缺字段、局部写回和不覆盖本地改动。评审建议与写入本地检出的命令应使用独立的数据和按钮。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[home]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/HomeEditor.tsx#L535-L581
[ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/ParallelComparisonEditor.tsx
[model]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/model.rs#L1343-L1429
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1040-L1079
[batch]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L3613-L3926
[compare]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/compareModel.ts
[auto]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10514-L10583
[judge-entry]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L7226-L7250
[judge]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L15019-L15291
[permission]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L12708-L12743
[test]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/parallelComparison.test.tsx
