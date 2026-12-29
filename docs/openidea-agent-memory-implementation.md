# OpenIDEA 规则与记忆实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

这个功能共用一个浏览页，底层有两条数据链。规则与指令从已知的项目和用户目录发现，按文件的格式和适用智能体展示。自动记忆另外展示 CLI 的可学习存储，并让 OpenIDEA 对支持的驱动交付读写策略。[页面][ui] · [Catalog 和策略][resolve]

## 1. 规则和记忆如何发现

1. Host 收集工作区根、用户目录、插件贡献和有效设置。普通工作区按规范化路径去重，底层还扫描常见 monorepo 容器下的子项目。默认发现与文件索引无关，结果来自实际文件。
2. 文件扫描区分可移植 `AGENTS.md` 及覆盖文件、Claude 的 `CLAUDE.md` 和 `.claude/rules`、Copilot 的指令文件、Cursor 的 MDC 规则、其他已支持的原生目录与自动记忆目录。
3. 每个条目包含稳定 ID、来源、规范化路径、类型、可写性与必要的预览元数据。相同文件通过规范化路径合并，并记录多个来源。仅通过 `@AGENTS.md` 引用同级文件的 Claude 包装文件可折叠到该条目。
4. 解析 frontmatter、路径 glob 和导入目标。缺失的引用、前缀与估算大小为界面提供警告和上下文。这些信息反映目录和文件状态。智能体何时读取规则取决于自己的搜索和上下文行为。

[文件发现][discover] · [内容解析][parse] · [Host 目录入口][host]

## 2. 自动记忆策略如何下发

| 驱动 | 作用域和运行方式 |
| --- | --- |
| Native Claude | 支持继承、读写和关闭。覆盖时由 `_meta.openidea.memory` 通知驱动设置自动记忆开关 |
| Native Codex | 支持继承、读写、只读和关闭。使用记忆与生成记忆是两个单独字段，只读对应 true/false |
| Hermes | 在自身用户配置中启用或关闭。Hermes profile 归到同一个自动记忆策略键，Host 通过原生配置路径修改 |
| 其他智能体 | 目录仍可展示已发现的文件。通用 ACP 适配器是否能管控自动记忆取决于能力，不能套用另一个驱动的原生开关 |

Claude/Codex 的优先级为 **有效的会话覆盖 → 工作区策略 → 全局策略 → 继承**。不受信工作区只允许其局部策略关闭记忆，不能靠局部配置打开。模式为 Inherit 时删除该作用域的覆盖项。在新建、恢复和分叉建立 peer 时重新计算当前交付载荷；运行中的 UI 状态与进程现状可能处于不同更新时点。[模式与作用域][resolve] · [驱动交付][delivery] · [设置命令][host]

## 3. 创建、提升、删除

创建行为按选中格式选目录和文件名，写纯 Markdown 或带 frontmatter 的规则。编辑器打开操作使用条目真实路径。提升把选中记忆的正文去掉原 frontmatter，带可选标题追加到项目根的 `AGENTS.md`，保存成功后才尝试删除可写源条目。删除和重置只针对相应的可写笔记或原生记忆目录，重置做 home 路径边界检查。面板「启用记忆」与「提升为指令」分别改变读取策略和实际文件内容。[写入、提升、重置][mutate] · [Host 操作][host]

## 4. OpenAir 接入与验证

先做目录发现、多来源展示和 VFS 打开。对创建与提升，先解析并显示目标路径，保留已有文件正文和 IDE 变更提示。读写策略只在适配器能明确接收时开放。验收覆盖同文件多来源、断开的导入、只读资源、项目策略关闭、Codex 只读及提升后源文件的状态。与[可观测性](openidea-agent-observability.md)对接时，启动资源和运行中实际读写应使用不同证据字段。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/MemoryPage.tsx
[resolve]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs#L450-L513
[discover]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs#L135-L440
[parse]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs#L1088-L1298
[host]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L2794-L2960
[delivery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs#L598-L640
[mutate]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/memory.rs#L653-L854
