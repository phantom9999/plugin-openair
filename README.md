# OpenAir

CLion 插件：将 OpenIDEA「智能体（Agents）」的 Chat UI 与多会话管理体验移植到 JetBrains CLion，统一通过 **ACP（Agent Client Protocol）** 驱动 **Claude Code**、**Codex** 和 **AGY（Google Antigravity）**。

> **架构**：Native Kotlin/Swing 侧栏与 IDE 集成 + 离线 JCEF React 19/TypeScript 编辑区 Chat UI（不监听任何本地端口）。  
> **兼容平台**：CLion 2026.3+（`sinceBuild = "263"`，仅强制依赖 `com.intellij.modules.platform` 与 `com.intellij.modules.jcef`）。

## 主要特性

- **侧栏 Session 管理（`OpenAir` ToolWindow）**：按状态自动分组（Pinned / Needs Input / Failed / Running / Ready / Archived）、实时搜索、未读提示与右键菜单（打开、重命名、置顶、归档、删除）。
- **编辑区多标签 Chat UI**：与代码文件同位置打开「新建任务页」与多个并行「Session」标签页，跟随 CLion 浅色/深色主题实时切换，支持长对话 `content-visibility` 离屏渲染优化。
- **三大 Harness 统一 ACP 接入**：支持 ACP v1/v2 双代协议透明协商与归一化、免发 Prompt 探测模型/思考强度/模式/斜杠命令（15 分钟 TTL 缓存）。
- **完整交互卡片**：流式 Markdown（含代码块一键复制与 `path:line` 点击跳转 CLion 编辑器）、可折叠思考过程、分类工具卡片（ANSI 终端输出 + 内联 Diff）、执行计划、内联权限审批、`elicitation/create` 表单问答、Subagent 子会话下钻、上下文用量圆环。
- **CLion 深度集成**：
  - `@` 项目文件补全（`ProjectFileIndex`）、`/` 斜杠命令补全、剪贴板图片粘贴与附件；
  - 编辑器 / Project View 右键 **Send to OpenAir Agent**（自动带 `@relative/path#Lstart-end`）；
  - 变更抽屉 + CLion 原生 `DiffManager` 对比 + 单文件回滚（自动刷新 VFS）；
  - `Cmd+F` / `Ctrl+F` 对话内查找、消息编辑回滚、从任意回复创建分支（`session/fork`）、失败重试；
  - **Git Worktree 隔离**（创建 `agent/<taskId>` 工作树、完成后一键应用回主工作区）；
  - **外部会话导入**（ACP `session/list`）与 **MCP Servers** JSON 配置透传；
  - `Settings > Tools > OpenAir` 设置页（默认审批模式、空闲进程释放、自定义 CLI 路径/参数/环境变量、一键在终端打开登录命令、MCP JSON 校验）。

## 前置条件

1. **CLion 2026.3+**（本机随附 JDK 25 JBR，位于 `CLion.app/Contents/jbr/Contents/Home`）。
2. **Node.js / pnpm**（用于构建 `webview/` 前端资源）。
3. **Gradle 9.1+**（已验证 Gradle 9.9.4）。
4. **本地 ACP CLI**（插件默认直接查找 `PATH` 上的可执行文件，不走 `npx`）：

| Harness | 默认查找命令 | 安装 / 登录参考 |
| --- | --- | --- |
| Claude Code | `claude-agent-acp`（兼容别名 `claude-acp`、`claude-code-acp`） | `pnpm add -g @agentclientprotocol/claude-agent-acp` / `claude auth login` |
| Codex | `codex-acp` | `pnpm add -g @agentclientprotocol/codex-acp` / `codex login` |
| AGY | `agy acp`（兼容别名 `antigravity`） | 安装 Google Antigravity CLI / `agy login` |

也可在 **Settings › Tools › OpenAir** 中为任意 Harness 指定自定义可执行文件路径、附加参数与环境变量。

## 常用命令

```bash
export JAVA_HOME=/Users/zhangyanan/Applications/CLion.app/Contents/jbr/Contents/Home

# 安装前端依赖 & 独立构建/预览
pnpm --dir webview install
pnpm --dir webview build
pnpm --dir webview dev

# 运行单元测试并打包插件 ZIP（输出到 build/distributions/）
gradle test buildPlugin

# 仅修改 Kotlin 代码时跳过前端构建
gradle test buildPlugin -PskipWebviewBuild=true

# 启动 CLion 2026.3 沙箱试运行插件
gradle runIde
```

本地 CLion 路径默认在 `gradle.properties` 中通过 `clionLocalPath` 配置；如需覆盖可写入已忽略的 `local.properties` 或传 `-PclionLocalPath=/path/to/CLion.app`。

## 快捷键

| 操作 | macOS | Windows / Linux |
| --- | --- | --- |
| 新建 OpenAir 任务 | `⇧⌘I` | `Ctrl+Alt+Shift+I` |
| 聚焦 Chat 输入框（仅 OpenAir Tab 选中时） | `⌘L` | `Ctrl+L` |
| 循环切换思考强度（仅 OpenAir Tab 选中时） | `⌥T` | `Alt+T` |
| 对话内查找（Session Tab 内） | `⌘F` | `Ctrl+F` |

## 安装本地构建包

运行 `gradle buildPlugin` 后，在 CLion 中打开 **Settings › Plugins › ⚙ › Install Plugin from Disk…**，选择 `build/distributions/plugin-openair-0.1.0-SNAPSHOT.zip` 并重启即可。

## 文档索引

- 贡献者与 Agent 开发指南：[AGENTS.md](AGENTS.md)
- 需求分析、OpenIDEA 架构剖析与 M0–M4 路线图：[docs/design-and-roadmap.md](docs/design-and-roadmap.md)
