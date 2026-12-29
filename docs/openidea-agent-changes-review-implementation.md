# OpenIDEA 智能体改动、工作树接收与代码审查实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

OpenIDEA 把「这次任务改过什么」「现在相对基线有什么差异」「哪个文件或 hunk 可以撤销」分成不同的数据。改动面板读 VCS 或任务快照，记录视图读历史证据，编辑器内审查另建逐文件队列。运行者仍是同一 `AgentTask`，各层用 cwd、任务 ID 与基线版本保持关联。[Host 接口][ops] · [改动面板][ui] · [编辑器审查][editor-review]

## 1. 工作目录、文件版本和基线

新 Git worktree 先解析项目的实际仓库和基准引用，记录基线提交、分支与任务 cwd。重用已有 worktree 会验证所在仓库和路径。项目可能是 Git 仓库的子目录，UI 路径相对项目与底层取文件的 repo-relative 路径不能混用。任务关联的外部或嵌套 worktree 可以通过工具历史或 VCS 获得部分只读视图，写回须经过独立的路径约束与可信检查。[创建与重用][worktree] · [有效基线和边界][changes-engine]

| 视图 | 左侧内容 / 证据 | 右侧及适用情况 |
| --- | --- | --- |
| Since Start | 任务起始提交，或当时已脏文件在 `<task>.before` 的备份 | 任务当前工作目录。在共享检出下用 touched 等证据限缩候选 |
| Last Turn | 最近一轮开始时的 `TurnStart`。文件内容可来自该轮快照和当时的 VCS 状态 | 现在的文件。比较的是轮次跨度 |
| Group | 与同一个工作树 HEAD 对齐的视图，另列从任务基线后创建的提交 | 未提交的工作区变更与按提交展开的历史 |
| Recorded | 工具事件、已存的编辑和路径证据 | 可在工作树已归档或 Git 状态归零后仍说明改过哪些文件。缺快照时只展示证据或可用的基线，不能保证可恢复 |
| 单个 Commit | 该提交的父提交 | 该提交本身。用只读版本打开 diff |

本地起始快照保存文件标记和必要的原始内容。每轮快照以及工具侧记录辅助归因，仍可能受到同一 checkout 的用户和其他任务并发编辑影响。非 Git 的适配路径由 `backend_changes` 使用 working-copy backend 优先处理。过期快照需在 UI 表示为不可用。[基线和归因][changes-engine] · [轮次检查点][turn-checkpoint] · [基线读取][before] · [保留策略][retention] · [其他 VCS 后端][backend]

## 2. 回滚、接收和撤销接收

| 动作 | 写入位置 | 条件和结果 |
| --- | --- | --- |
| Roll Back 文件 | 智能体自己的 checkout 或托管 worktree | 仅处理该视图下允许还原的路径，用相应任务或轮次基线恢复。缺失基线或只读路径不能按正常撤销处理 |
| 回滚对话并恢复文件 | 任务历史与该任务工作区 | 按保留轮数找开始快照，选择带文件恢复时才触碰文件。和单纯从旧消息分叉是不同操作 |
| Accept | 目标项目本地 checkout | Worktree 任务停止后才可做。先验证两侧路径，再比较本地文件与基线或本任务上次写入内容；已被用户独立修改则报告 skipped。复制的是未提交文件变化 |
| Undo Accept | 目标项目本地 checkout | 用 `<id>.applied` 台账恢复覆盖前字节。只有当前字节仍等于先前写入结果的文件才可无冲突撤销；之后被编辑的文件会保留 |
| Swap | 同一比较任务场景的本地 checkout | 先撤销上一个候选的已接收文件，再尝试接收新候选。汇总 skipped，两个阶段之间可能出现部分结果，应以实际返回和文件状态为准 |

接收轨迹以文件为单位记录前态和已写入内容标识，支持重复接收同一任务的新版本，避免覆盖来自其他任务的新内容。重命名、删除、CRLF 和工作树路径边界有单独处理。[接收、撤销和交换][apply] · [文件检查和备份][ledger] · [撤销验证][undo] · [回合回滚][rewind]

## 3. 两种代码审查

**Diff 行内评论**按任务 ID、文件路径、行范围、左/右侧、提交和 base scope 关联。右侧当前文件评论可在兼容的比较视图中显示。左侧基线评论跟随其对应的基线，避免贴到别的版本。编辑改变行号时尝试重新映射范围，必要时基于文本寻找。提交审查把评论及上下文格式化为对话 prompt。[评论数据、锚点和格式化][comments] · [Diff 审查 UI][diff-review]

**普通编辑器内审查**收集满足条件的本地智能体写入，并区分智能体和之后的用户编辑。Host 生成逐文件 review 条目和 hunks，编辑器挂载行内保持/撤销操作。撤销先计划并检查当前文档/磁盘是否还与记录一致，再改写并更新队列；过期和来源不明的记录不能用于盲写。确认内容与基础文本存到单独的 review store，重启时恢复可验证的数据。它与 IDE 对前置权限请求的允许动作处于不同阶段。[审查状态][review] · [持久化][review-store] · [Host 审查入口][review-ops] · [编辑器 UI][editor-review]

## 4. OpenAir 接入与验证

复用 [ChangeTracker](../src/main/kotlin/com/openair/vcs/ChangeTracker.kt)、[WorktreeManager](../src/main/kotlin/com/openair/vcs/WorktreeManager.kt) 与 [NativeDiffOpener](../src/main/kotlin/com/openair/vcs/NativeDiffOpener.kt)。先定义 Diff 的 base scope 和可操作范围，保持 CLion VFS 刷新和未保存文档语义。验收覆盖起始脏文件、同目录并发编辑、嵌套仓库、路径移动、快照回收、接收后用户再编辑、交换部分失败及评论换基线。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1694-L1790
[ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/ChangesTab.tsx
[editor-review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/review/editor.ts
[worktree]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/worktree.rs#L654-L861
[changes-engine]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L6178-L6414
[turn-checkpoint]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L8247-L8439
[before]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L6674-L6806
[retention]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/checkpoint_retention.rs
[backend]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/backend_changes.rs
[apply]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L7070-L7224
[ledger]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/worktree.rs#L1662-L1828
[undo]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/worktree.rs#L1830-L1935
[rewind]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L4547-L4700
[comments]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/diffReviewComments.ts
[diff-review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentDiffReview.tsx
[review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/review.rs#L1917-L2209
[review-store]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/review/store.rs
[review-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1144-L1208
