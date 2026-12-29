# OpenIDEA 智能体工作区、输入上下文与 IDE 联动

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

右侧工具窗口、编辑器会话标签、命令面板、项目视图和终端通过 task ID 或目标引用相连。工作区代码处理打开位置、排序和交互；运行与持久化详见[会话生命周期](openidea-agent-session-lifecycle.md)。[功能注册][actions] · [侧栏][sidebar] · [会话编辑器][session]

## 1. 任务列表、分组和打开会话

`agent_subscribe` 注册项目窗口订阅者，合成当前作用域允许的任务和自动化额外任务。前端 `useTaskList` 根据状态、置顶、手动分组、自动化筛选及搜索文本生成列表。正在启动和正在工作可显示在同组，等待权限、失败、中断、额度和归档各有状态。Swarm 成员和并行候选有父级入口。多项目窗口在操作前要定位任务所归属的项目或 owner host。[订阅][subscribe] · [列表选择器][list] · [状态映射][state]

项目的 pins、groups、manual order 通过 `agent_organize` 带 revision 同步。宿主校验请求根目录与窗口项目一致。批量拖放先取当前选中的任务 ID，再更新排序或组归属。打开会话依据任务 ID 复用已有编辑器，或按位置偏好在工具窗口打开。归档、重命名、复制 CLI 会话 ID、删除、导入与导出有独立命令；关闭标签和停止任务分别处理。[分组状态][organize] · [Host 保存][organize-op] · [窗口路由][routing] · [菜单动作][task-actions]

## 2. 草稿、引用和附件如何形成 prompt

1. Composer 使用独立草稿键，项目新任务、会话、旧消息编辑和其他嵌入输入区分开。草稿和提示历史有前端持久化，实际提交内容由 Host 保存。
2. 编辑器的 `@` 联想把文件、行范围或选区表示为引用。当前编辑器文件可以成为默认 chip，发送前可移除。「发送给智能体」先解析编辑器选择或文件列表；同时存在多个终端和会话输入目标时弹出选择，最近使用的目标排在最前面。
3. `/` 菜单合并驱动已知命令和 IDE 解析后的技能。不同命令可能作为 prompt 文本、会话操作或计划入口。技能的显隐和交付能力见[技能实现](openidea-agent-skills-implementation.md)。
4. 文本、文件引用和附件分开传递。图片、文件选中内容、终端结果或粘贴文本各有长度或大小限制。序列化时按文件、选区、cwd 与驱动能力生成对应的内容块。
5. 对支持的终端 CLI，引用先转换成目标终端可理解的路径/行号文本并写入输入区。这里使用的是终端输入路由，不创建 IDE 会话，也不由 IDE 擅自提交该输入。

[草稿存储][draft] · [Composer][composer] · [引用表示][references] · [附件][attachments] · [终端路由][terminal]

## 3. 依赖 IDE 当前上下文的操作

| 操作 | 实现和结果 |
| --- | --- |
| 诊断失败测试 | 从测试动作取得名称、位置、期望/实际与输出，生成可检阅的草稿，交给最后使用的输入区 |
| 生成提交说明 | 取 Git 当前改动和有限的历史主题，对整个 patch 与单文件分别做预算。用临时智能体生成说明，提取文本并回填提交输入框 |
| 优化提示词 | 对当前可见输入框注册优化目标。执行有取消和版本检查，结合模型和只读能力运行改写。原草稿作为撤销基线，生成结果回到输入框 |
| Markdown 导出 | 加载任务历史，按回合渲染人类、智能体、工具、问答和变更等，工具长输出分段或截断。生成安全默认文件名并经保存入口输出 |
| 工具窗口/编辑器查找 | 侧栏搜索查任务元信息，会话查找与 TurnRail 在回合和对话行上定位。任务切换或过滤时采用不同的数据集 |

[测试诊断][test] · [生成提交说明][commit] · [优化与撤销][optimize] · [会话导出][export] · [查找][find]

## 4. OpenAir 接入与验证

侧栏使用 Swing 的任务视图并保留会话 ID 路由。编辑器选区和 VFS 路径由 Kotlin 转换为 bridge 消息，JCEF 维护输入、候选和临时草稿。应测试 Tab 切换确实投递到上次使用的 composer、终端引用不自动执行、导出长会话时读取到完整历史、用户在异步优化期间修改草稿时保留新输入，以及关闭标签与停止后台任务互不混淆。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[actions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/index.ts
[sidebar]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentsView.tsx
[session]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SessionEditor.tsx
[subscribe]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L36-L70
[list]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/useTaskList.ts
[state]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/model.ts#L233-L272
[organize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/organize.ts
[organize-op]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L121-L136
[routing]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/taskWindowRouting.ts
[task-actions]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/taskActions.ts
[draft]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/storePersistence.ts
[composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/Composer.tsx
[references]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/references.ts
[attachments]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/attachments.rs
[terminal]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/terminalAgent.ts
[test]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/testFailure.ts
[commit]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/commitMessage.ts
[optimize]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/optimizePrompt.ts
[export]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/exportMarkdown.ts#L289-L487
[find]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/FindBar.tsx
