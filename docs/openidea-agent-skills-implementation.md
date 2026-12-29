# OpenIDEA Skills 技能实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

技能页在 Host 上发现 `SKILL.md`，为每个名称解析运行模式，并向会话命令菜单和支持的原生 CLI 分别交付。三个层次是**目录条目、有效策略、驱动实际能力**。这解释了同一 Skill 可以在菜单显示、在某些驱动自动发现、或只在 UI 中被过滤。[页面][ui] · [发现和策略][discovery] · [会话交付][delivery]

## 1. 发现顺序与策略

目录依次纳入工作区的约定路径、浅层 monorepo 子项目、项目索引发现的深层包、用户目录及插件贡献。规范路径相同的目录合并来源，名字相同而路径不同的条目使用先发现的资源。解析 frontmatter 的名称、描述、调用提示、用户可调用性、路径约束与警告。插件贡献还保存插件 ID 和显示名。[目录遍历][discovery] · [文件解析][parse]

有效模式按以下顺序决策。

1. 受限工作区自身的 Skill 强制 `Off`。
2. 会话覆盖优先于工作区设置；受限项目的工作区配置只可贡献 `Off`。
3. 全局设置，其次 frontmatter 默认值。标注禁用模型自行调用的 Skill 默认 `SlashOnly`，其余默认为 `Auto`。
4. 设置页修改作用域中的 `agents.skills`。当前实现把在全局或工作区选择 `Auto` 处理为移除该层覆盖，所以还要按下层或文件默认值重新解析结果。设置不直接改写 `SKILL.md`。[策略优先级][resolve] · [模式设置命令][host]

## 2. 交付与调用差别

| 驱动或入口 | 应用方式 |
| --- | --- |
| Claude Code 原生 | 已在原生目录的技能不重复放置；其他选中资源临时加入该任务的技能树，交付额外目录及 off、user-invocable-only 覆盖 |
| Codex 原生 | `Auto` 可以交付技能额外路径。不自动启用的内建发现路径按驱动支持生成禁用配置，显式调用菜单仍独立处理 |
| Copilot 原生 | 把 Auto 的技能放入临时技能目录，传入 skill directories 和 disabled names |
| 通用 ACP | 不交付原生技能目录，使用 IDE 侧 `/` 菜单过滤与补齐。适配器自身如何解释手输命令或加载本机技能由其决定 |

每次准备原生会话时重建对应的暂存树。Unix 可链接原始目录，Windows 走复制分支。清理删除临时树。菜单对 CLI 已提供的命令和目录解析出来的命令合并，并剔除 off 或禁止用户调用的 Skill。[暂存实现][delivery] · [菜单合并][menu]

## 3. 浏览、预览和安装 GitHub 技能

来源可以指定仓库、子目录和 ref。Host 找出候选 `SKILL.md`，预览选中的子树和静态检查告警。安装请求再次携带预览时固定的来源和树身份，从已预览的内容写入 `~/.agents/skills` 或工作区的 `.agents/skills`。工作区安装要求项目可信。安装路径检查、暂存提交、取消和覆盖冲突限制都在 Host。[导入的 Host 接口][host] · [下载和暂存][install] · [预览后分支移动测试][install-tests]

## 4. OpenAir 接入与验证

从文件扫描和结构化的 `/` 菜单开始，区分会话覆盖与长期配置。对通用 ACP 在 UI 中准确说明能控制的范围。验收用互斥案例覆盖工作区同名覆盖用户、符号链接同路径、Off 移除已缓存提示、用户不可调用、分支移动后固定预览内容、受限项目禁止安装。插件来源见[Agent 插件](openidea-agent-plugins-implementation.md)。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[ui]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/SkillsPage.tsx
[discovery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs#L169-L329
[parse]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs#L438-L545
[resolve]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs#L545-L598
[delivery]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs#L600-L725
[menu]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skills.rs#L830-L895
[host]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L2458-L2606
[install]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skill_installer.rs#L1373-L1549
[install-tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/skill_installer.rs#L2101-L2193
