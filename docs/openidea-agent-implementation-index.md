# OpenIDEA 智能体实现文档索引

以 OpenIDEA 提交 [4a2d2164][revision] 为统一源码基线。想先核对页面字段和位置，可以查看[设置调研](openidea-agent-settings.md)的布局线框。想从操作入口找功能，可以查看[智能体功能综述](openidea-agent-implementation-overview.md)。此索引的范围为智能体设置与会话工作流，排除 MCP 和模型提供商。

## 智能体设置

| 设置 / 功能 | 实现文档 | 主要内容 |
| --- | --- | --- |
| 常规 | [常规设置](openidea-agent-general-implementation.md) | 设置默认值、恢复和空闲释放、发送与语音、会话显示和用量 |
| 编程智能体 | [编程智能体管理](openidea-agent-coding-agents-implementation.md) | CLI 发现、启动覆盖、自定义与导入、Registry、安装更新和登录 |
| 权限 | [权限与命令审批](openidea-agent-permissions-implementation.md) | 全局和项目规则、任务审批模式、ACP 请求、问答和取消 |
| 规则与记忆 | [规则与记忆](openidea-agent-memory-implementation.md) | 文件发现、去重、路径匹配提示、读写策略、提升到 AGENTS.md |
| 技能 | [Skills](openidea-agent-skills-implementation.md) | 目录发现、作用域、Slash 菜单和驱动交付、预览和安装 |
| Agent 插件 | [Agent 插件与市场](openidea-agent-plugins-implementation.md) | 原生插件目录、能力确认、市场安装、插件资源归属 |
| 自动化 | [智能体自动化](openidea-agent-automations-implementation.md) | 定时规则、会话计划、调度互斥、恢复、运行历史、后台宿主 |
| Swarm | [Swarm 实现分析](openidea-swarm-implementation.md) | 协调者、成员、工作树、SSH、消息、调度和界面同步 |
| 可观测性 | [可观测性实现分析](openidea-agent-observability.md) | 使用证据、归因、会话瀑布图、工作区 JSONL 索引、OTLP |

## 跨页面工作流

| 工作流 | 实现文档 | 主要内容 |
| --- | --- | --- |
| 工作区与输入 | [工作区、输入上下文与 IDE 联动](openidea-agent-workbench-implementation.md) | 侧栏、分组、搜索、草稿、引用和附件、终端、提交说明、提示词优化、导出 |
| 任务与会话 | [任务运行、会话历史与恢复](openidea-agent-session-lifecycle.md) | 创建、排队和 steer、流式事件、快照、外部历史、分叉和交接 |
| 改动与审查 | [改动、工作树接收与代码审查](openidea-agent-changes-review-implementation.md) | VCS 基线、轮次快照、Diff、文件接收/撤销、行内审查 |
| 并行对比 | [并行对比与评审智能体](openidea-agent-parallel-comparison-implementation.md) | 批次创建、独立工作树、候选查看、评审 scorecard 与手动采纳 |

专项文档将 OpenIDEA 源码事实与 OpenAir 接入参考分别描述。迁移到 OpenAir 时，现有 ACP 客户端、Kotlin 任务状态与 JCEF 消息契约是接入边界；只在适配器能提供相应能力时显示或启用相应操作。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
