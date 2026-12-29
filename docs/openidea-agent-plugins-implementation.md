# OpenIDEA Agent 插件与市场实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

「Agent 插件」浏览并管理智能体 harness 支持的扩展包。IDE 将插件清单、能力和来源统一在 `AgentPluginCatalog`，按 Claude、Codex、Copilot 各自的规则发现和安装。它也把已启用插件贡献的资源投影到会话相关目录，因此会话和可观测性可以识别该资源所属的插件。[页面][ui] · [发现][discover] · [Catalog][resolve]

## 1. 已安装列表与启用状态

1. 扫描当前项目和用户的原生插件目录、注册清单及市场来源。一个条目有 owner-qualified ID、生态、作用域、来源目录、原生可用状态、能力清单和必要的审批信息。
2. `resolve_plugins` 为普通配置值按可信工作区、全局值、内置默认值取有效设置。Secret 类型会在目录结果中清除可见值。工作区插件在项目受限时被关停。
3. 需要能力同意的插件使用当前能力标识查询已审批记录。能力摘要变化后必须重新确认。没有计算出能力标识的条目无法命中旧审批。
4. 用户点击切换时，Host 重新发现并按**完整 ID 与作用域**找原生插件。工作区插件要求项目可信。页面提交的能力摘要必须与当前重新发现的内容匹配，随后调用该生态的原生配置写入器。
5. 写入后重建当前目录，发送资源投影相关事件，其他已打开项目可以更新。后续启动的会话根据有效目录装配资源，同一会话中的运行状态依赖其驱动是否重新加载。

[有效状态][resolve] · [开关和审批][toggle] · [原生配置写入][native] · [投影][project]

## 2. 市场到安装的调用链

| 阶段 | Host 行为 |
| --- | --- |
| 添加来源 | 保存市场来源配置，和原生发现的市场合成目录。UI 可在市场页选择、浏览和预览 |
| 预览 | 解析仓库或本地路径、选定子目录，检查包元数据和能力，返回文件信息、静态告警、来源与版本身份 |
| 再验证 | GitHub 源固定预览的 commit 和 tree，确认两者一致后读取相同子树。本地源重新扫描并比较内容标识。有告警需明确确认，新增能力按当前清单检查 |
| 安装 | 按生态和作用域选择允许的原生目标目录；Claude/Codex 的某些来源必须来自命名市场，Copilot 仓库配置也有市场限制。使用暂存与原生配置写入，向目录补来源信息 |
| 生效 | 安装完成刷新列表。已启用且允许贡献的插件使用稳定的插件身份建立 Skill 根和 Memory 条目，供会话、技能页、记忆页和聚合使用 |

这些操作的取消以 request ID 为单位。安装操作校验实际写入对象，目录的显示和能力确认与写磁盘也分开。[市场入口][market-ops] · [预览][preview] · [安装实现][install] · [投影与来源][project]

## 3. 数据与操作边界

Agent 插件主要复用 CLI 的厂商包格式和原生安装状态，和 IDE 自身的 WASM 插件使用不同生态。会话目录可以汇合资源贡献，但是保留原生态、ID、作用域和可执行能力信任信息。静态预览只能说明检查发现的内容，不能证明包运行时的所有行为。会话里的资源用量应由实际事件归因，已启用状态只能说明资源可用。[能力检查][inspect] · [插件用例][tests] · [可观测性](openidea-agent-observability.md)

## 4. OpenAir 接入与验证

先接只读目录与资源归属；启用或安装时再引入生态专用的配置写入器。测试具备同名不同来源包、项目失信时停用、能力变化触发重审、预览后本地目录变化、安装取消和原生配置不能写入。开启或关闭插件后应让技能、指令目录及用量归因各自刷新，避免复制资源时丢失来源。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentPluginsPage.tsx
[discover]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L135-L227
[resolve]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L968-L1038
[toggle]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L3039-L3108
[native]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L619-L712
[project]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L1104-L1245
[market-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L3111-L3264
[preview]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L1421-L1564
[install]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L1566-L1810
[inspect]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/mod.rs#L2700-L2808
[tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/plugins/tests.rs
