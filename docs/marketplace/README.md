# JetBrains Marketplace 发布素材（OpenAir）

本目录包含用于 JetBrains Marketplace 插件详情页（以及 GitHub README）的文案、图标和宣传预览图。

> **建议**：JetBrains Marketplace 面向全球开发者，插件主详情页推荐使用英文版本（`description.en.html`）；中文版（`description.zh.html`）可用于中文社区、内部文档或 README。

## 文件清单

| 文件 | 用途 | 规格 / 说明 |
| --- | --- | --- |
| `pluginIcon.svg` | 插件图标（浅色主题） | 40 × 40 SVG，可直接用于 Marketplace 与 `META-INF/pluginIcon.svg` |
| `pluginIcon_dark.svg` | 插件图标（深色主题） | 40 × 40 SVG，可直接用于 `META-INF/pluginIcon_dark.svg` |
| `description.en.html` | Marketplace 英文详情描述 | 仅使用 JetBrains 支持的安全 HTML 标签 |
| `description.zh.html` | 中文详情描述 | 仅使用安全 HTML 标签 |
| `change-notes.html` | 更新说明静态备份 | 已改为由根目录 `CHANGELOG.md` + `org.jetbrains.changelog` 自动生成注入 |
| `hero-banner.jpg` | 顶部宣传封面图 | 16:9 横幅，适合放在介绍顶部或社交预览 |
| `screenshot-new-task-light.jpg` | 浅色主题新建任务图 | 16:9，展示 Agent/Model/Effort 选择、多会话侧栏与 Git Worktree 隔离 |
| `screenshot-architecture.jpg` | 架构示意图 | 16:9，展示 Native Swing + 离线 JCEF + ACP v1/v2 三大 CLI |

> **提示**：上述 JPG 宣传图由 AI 生成用于视觉展示与概念说明。建议后续在 CLion 2026.3 实际运行插件后，可补充一张深色主题 Chat 对话界面的真实截图（含 Thinking、工具调用 Diff 与权限审批卡片）。

## Marketplace 表单推荐填写项

- **Plugin Name**: `OpenAir`
- **Plugin ID**: `com.openair.plugin`
- **Category**: `AI` / `Code Tools`（或 `Tools Integration`）
- **Tags**: `AI`, `Agent`, `ACP`, `Claude Code`, `Codex`, `Antigravity`, `CLion`, `Chat`, `Git Worktree`
- **Short Summary（一句话简介）**:
  - EN: `Modern multi-session Chat UI for coding agents (Claude Code, Codex, AGY) over ACP in CLion.`
  - ZH: `在 CLion 中通过 ACP 统一驱动 Claude Code、Codex 与 AGY 的多会话 AI 编程工作台。`
- **Supported IDE**: `CLion 2026.3+`（`sinceBuild = "263"`）
- **Dependencies**: `com.intellij.modules.platform`, `com.intellij.modules.jcef`

## 截图上传与排序建议

在 JetBrains Marketplace 后台 **Manage › Screenshots** 中上传图片（单张建议 ≤ 2 MB，PNG/JPG）：

1. `hero-banner.jpg` — *OpenAir: Multi-Agent ACP Workspace for CLion*
2. `screenshot-new-task-light.jpg` — *New Task Composer with Model Picker & Git Worktree Isolation (Light Theme)*
3. `screenshot-architecture.jpg` — *Offline Hybrid Architecture: Native Kotlin + JCEF + ACP v1/v2*
4. *(可选补充)* 深色主题运行中的真实 Session 对话截图（展示 Thinking、内联 Diff 与权限审批卡片）

## 嵌入到插件 JAR 的可选步骤

如果你想让插件在 CLion 内 **Settings › Plugins** 页面也直接显示图标与富文本描述：

1. 将 `pluginIcon.svg` 与 `pluginIcon_dark.svg` 复制到 `src/main/resources/META-INF/`。
2. **插件描述 / `description`**：已通过 `build.gradle.kts` 自动读取 [description.en.html](description.en.html) 写入最终 `plugin.xml`，只需编辑该 HTML 文件即可。
3. **What's New / `changeNotes`**：已通过 `org.jetbrains.changelog` 接入根目录 [CHANGELOG.md](../../CHANGELOG.md)，发版时只需更新对应版本段落即可自动写入最终 `plugin.xml`。
