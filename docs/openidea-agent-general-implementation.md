# OpenIDEA 智能体常规设置实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

「常规」页把会话运行策略和对话偏好放在一处。前者由 Host 在任务运行时读取，后者大多由 React 消费。设置定义在通用设置模块的 `agents.chat`，客户端通过 `useAgentSettings` 合并已同步的数据与默认字段，Rust 的 `AgentSettings` 提供宿主侧默认值。[设置定义][page] · [客户端默认值][client] · [宿主结构][defaults]

## 1. 会话恢复和资源释放

| 配置 | 默认 | 生效机制 |
| --- | --- | --- |
| `networkRetryWindow` | 1 小时 | Host 安装恢复策略读取器。任务进入实作识别的网络故障分支时记录中断并安排重试。在窗口内恢复连通后走会话恢复，普通工具错误保留原来的失败路径 |
| `resumeInterrupted` | 询问 | 重新打开项目时依据已持久化的中断状态判断。权限挂起、共享本地 checkout 等需要确认的情况优先，配置为自动也要经过检查 |
| `idleReleaseMinutes` | 5 分钟 | 可恢复会话在没有活动后排定回收，调度和触发时检查任务状态。新工作会使旧回收计划失效。释放断开 live peer，保留任务和会话 ID，下次输入按能力重连。0 禁用定时释放，最大 1440 分钟 |
| `confirmTerminateOnClose` | 开 | 窗口关闭守卫单独检查仍运行的任务及相关工作，再决定是否显示确认。关闭行为和保存中断状态由窗口生命周期处理 |

Host 的设置变化会影响后续读取和空闲重排。恢复详情和导入历史的区别见[会话生命周期](openidea-agent-session-lifecycle.md)。[项目钩子][hooks] · [网络恢复][network] · [空闲回收][idle] · [窗口关闭守卫][close]

## 2. 发送、文件上下文和语音

- **发送键和忙时行为。** Composer 对同一输入维护提交、换行和反向发送操作。默认 Enter 提交，忙时默认排队。修饰键可选另一条路径。SessionComposer 从任务状态和运行能力决定正常提交、入队或者即时 steer。排队后的内容和可编辑草稿有不同生命周期。[输入实现][composer] · [忙时发送][session]
- **附加当前文件。** Composer 用 active editor path 产生隐式引用 chip。用户移除时只影响该条草稿。编辑旧消息和自动化 prompt 有各自的上下文来源，提交时把引用接到结构化 prompt 数据中。[引用入口][composer]
- **听写和朗读。** 听写按钮受平台能力和配置控制，向现有草稿插入识别文字，提交仍走正常输入路径。自动朗读跟踪最后一轮回复，需启用、回复完成且会话满足朗读条件。选音、速率和预览走统一朗读层。[语音设置][page] · [听写用例][dictation] · [消息监听][messages] · [朗读实现][read-aloud]

## 3. 渲染、用量和代码审查

| 配置区域 | 消费者 | 实现职责 |
| --- | --- | --- |
| 工具调用、思考和输出 | `Stream`、`toolEntries` | 读取同一时间线，切换分组、细节折叠与输出展开 |
| 平滑流式文本 | 消息与思考组件 | 按当前工作状态逐步揭示已到达的文本，渲染节奏与 ACP 分块独立 |
| 宽度、正文和代码字体 | Home/Session 容器及字体选择器 | 配置切换容器宽度，Stream 对宽度或字号变化重新测量。正文与代码有独立的继承、回退和大小 |
| 上下文、限额和费用 | 会话输入区和用量组件 | 只在启用并有对应数据时展示。上下文窗口、订阅额度和费用来自不同事件 |
| Claude Code 状态行 | `useClaudeStatusline` 与 Host 状态行命令 | 以可用项目、会话和 CLI 类型为门槛，Host 按项目可信状态决定是否运行用户已有的 statusLine 命令 |
| 编辑器内审查 | `review/editor.ts` 与 Host review 管道 | 开关控制满足条件的写入是否产生编辑器内标记，详见[改动审查](openidea-agent-changes-review-implementation.md) |

[工具视图][tools] · [Stream 布局][stream] · [会话用量][session] · [状态行][status] · [编辑器审查][review]

## 4. OpenAir 接入与验证

运行项由 [TaskManager](../src/main/kotlin/com/openair/session/TaskManager.kt) 读取，渲染项由 bridge 传给 Webview。对空闲回收测试新消息打断旧定时器、不可恢复任务不回收、重连回到原会话。输入区验证排队和即时发送使用一致的附件引用信息。对话字体、宽度和工具展示可用同一段 ACP 录制历史做对照。关闭守卫、语音和状态行按各自的平台能力接入。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[page]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/settings/pages/tools.tsx#L1058-L1274
[client]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/platform/agentSettings.ts
[defaults]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-core/src/settings.rs#L156-L304
[hooks]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/project.rs#L1825-L1845
[network]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L9694-L9764
[idle]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/lib.rs#L10145-L10263
[close]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/app/closeGuard.ts
[composer]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/Composer.tsx
[session]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/SessionComposer.tsx
[dictation]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/composerDictation.test.tsx
[messages]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/messages.tsx#L120-L167
[read-aloud]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/readAloud.ts
[tools]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/toolEntries.tsx
[stream]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/session/Stream.tsx
[status]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/statusline/useClaudeStatusline.ts
[review]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/review/editor.ts
