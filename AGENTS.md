# OpenAir — contributor guide

CLion (IntelliJ Platform) plugin bringing an OpenIDEA-style Chat UI and multi-session
management to **Claude Code**, **Codex**, and **AGY (Google Antigravity)** over the
**Agent Client Protocol (ACP)**.

Hybrid architecture:
- **Native Kotlin / Swing** for the right-hand `OpenAir` tool window (sessions sidebar),
  settings page, native `DiffManager`, context menus, keymaps, VFS refresh, and file navigation.
- **JCEF + React 19 / TypeScript (Vite)** for the editor-area `New Task` and `Session` Chat UI
  tabs, served offline via `CefSchemeHandlerFactory` (`http://openair.local/`) with live CLion
  theme CSS variables (`--oa-*`).

Stack: **Kotlin 2.4.21** · **JDK 25** (CLion 2026.3 bundled JBR) · **Gradle 9.9.4** ·
**IntelliJ Platform Gradle Plugin 2.20.1** · **CLion 2026.3+ (`sinceBuild = "263"`)** ·
**React 19 / TypeScript 5.7 / Vite 6.x**.

## Layout

- `src/main/kotlin/com/openair/acp/` — ACP protocol layer (zero IDE UI coupling):
  - `ShellEnvResolver.kt` — login-shell `PATH` / env probing (cached) + common global bin dirs.
  - `JsonRpcTransport.kt` — stdio NDJSON JSON-RPC 2.0 child-process transport + stderr ring buffer.
  - `AcpDialect.kt` — dual-generation ACP v1/v2 negotiation (`initialize` `info` detection, v2 `state_update`).
  - `AcpNormalizer.kt` — normalizes ACP v2 `session/update` notifications into unified v1 shapes.
  - `AcpConfigParser.kt` — `configOptions` (select / grouped / boolean), legacy `modes`/`models`, commands, usage.
  - `ProviderRegistry.kt` — built-in Claude Code, Codex, and AGY specs + overrides (`OpenAirSettings` & `providers.json`).
  - `AcpClient.kt` — high-level client (`newSession`, `loadOrResumeSession`, `forkSession`, `listSessions`, `prompt`, `cancel`, `setConfig`, `elicitation/create`).
  - `ModelDiscoveryService.kt` — prompt-free ephemeral `session/new` discovery with 15 min TTL / 30 s cooldown cache.
- `src/main/kotlin/com/openair/session/` — domain model & task engine:
  - `Models.kt` — `AgentTask`, `AgentEntry`, `AgentStatus`, `AgentChange`, `AgentFormField`, `ExternalSessionInfo`, etc.
  - `TimelineReducer.kt` — folds `session/update` into entries (64 KB output tail cap, tool inference, diffs, subagents, elicitations, rollback truncation).
  - `TaskStore.kt` — atomic JSON persistence under `<systemPath>/openair/<projectHash>/tasks/`.
  - `TaskManager.kt` — project service: state machine, 40 ms flush batching, 250 ms debounced save, configurable idle release, queue, permissions, elicitations, subagent routing, fork/rollback/retry, external import.
- `src/main/kotlin/com/openair/vcs/` — Git & change tracking:
  - `ChangeTracker.kt` — pre-edit snapshots & line diff aggregation (falls back to `git show HEAD:<rel>`).
  - `NativeDiffOpener.kt` — opens IntelliJ `DiffManager` and performs rollback + VFS refresh.
  - `WorktreeManager.kt` — `git` CLI worktree isolation (`<project>.worktrees/<taskId>`, branch `agent/<taskId>`) and apply-to-main.
- `src/main/kotlin/com/openair/settings/OpenAirSettings.kt` — app-level persistent settings (`openair.xml`), CLI args/env parsers, and MCP servers JSON parser/validator.
- `src/main/kotlin/com/openair/ide/` — IntelliJ Platform integration:
  - `bridge/` — `BridgeProtocol.kt`, `WebviewBridge.kt`, `LocalResourceSchemeHandler.kt`, `ThemeSyncService.kt`.
  - `context/ProjectFileSearchService.kt` — cached `ProjectFileIndex` search for `@` mentions.
  - `editor/` — `OpenAirVirtualFile.kt`, `OpenAirEditorService.kt`, `OpenAirFileEditorProvider.kt`, `OpenAirTabTitleProvider.kt`, `OpenAirChatEditor.kt`.
  - `toolwindow/` — `OpenAirToolWindowFactory.kt` (native grouped sidebar + popup menu), `ImportSessionsDialog.kt`.
  - `settings/OpenAirSettingsConfigurable.kt` (`Settings > Tools > OpenAir`).
  - `actions/` — `NewTaskAction.kt`, `SendToAgentAction.kt`, `FocusComposerAction.kt`, `CycleThoughtLevelAction.kt`.
- `src/main/resources/META-INF/plugin.xml` — plugin descriptor (`com.openair.plugin`).
- `webview/src/` — React frontend:
  - `bridge/` — `types.ts`, `client.ts` (typed host/web protocol + browser preview mock).
  - `views/` — `HomeView.tsx`, `SessionView.tsx`.
  - `components/` — `ComposerInput.tsx`, `ConfigPickers.tsx`, `ContextMeter.tsx`, `Markdown.tsx`, `AnsiText.tsx`, `ThinkingFold.tsx`, `ToolCard.tsx`, `PlanCard.tsx`, `PermissionCard.tsx`, `ElicitationCard.tsx`, `SubagentCard.tsx`, `ChangesDrawer.tsx`, `FindBar.tsx`.
  - `styles/` — `tokens.css`, `global.css`.
- `src/test/kotlin/com/openair/` — standalone JUnit 5 unit tests (no IDE fixture startup).
- `docs/design-and-roadmap.md` — requirements, OpenIDEA analysis, architecture, and M0–M4 roadmap.

## Rules & Invariants

- **Direct ACP binaries, no `npx` by default**: built-ins look up local executables directly on the resolved login-shell `PATH` (plus common global package-manager dirs):
  - `claude-acp` → `claude-agent-acp` (aliases: `claude-acp`, `claude-code-acp`)
  - `codex-acp` → `codex-acp`
  - `antigravity-acp` → `agy acp` (alias: `antigravity`)
  - User overrides (`Settings > Tools > OpenAir` or `<config>/openair/providers.json`) strictly take precedence.
- **Offline JCEF only**: never bind a local HTTP/WebSocket port; serve `webview/dist` from plugin resources via `http://openair.local/`.
- **Minimal platform dependencies**: `plugin.xml` only requires `com.intellij.modules.platform` and `com.intellij.modules.jcef`. Git uses standard `git` CLI; Terminal integration uses safe reflection fallback with clipboard copy.
- **Never pollute user repositories**: all task history, subagent logs, and model discovery caches live under `PathManager.getSystemPath()/openair/`.
- **Keep unit tests IDE-free**: guard calls to `ApplicationManager`, `LocalFileSystem`, `VirtualFileManager`, `OpenAirSettings.instanceOrNull()`, and `PathManager` when `ApplicationManager.getApplication() == null` so plain JUnit 5 tests pass cleanly.
- **Protocol parity**: every message/field added to `BridgeProtocol.kt` or `session/Models.kt` must stay strictly mirrored in `webview/src/bridge/types.ts` (and mock handlers in `client.ts`).
- **Theming**: style webview components exclusively via `--oa-*` CSS variables injected by `ThemeSyncService.kt`; check both light and dark CLion themes.
- **Dependencies**: prefer zero new npm/Maven dependencies unless clearly justified (`gson` and `react` 19 are already available).
- **Build & test delegation**: when working in this repo with the user, do not run heavy Gradle/build commands unless requested — give the user the exact command to run locally.

## Commands

Point `JAVA_HOME` at CLion's bundled JBR 25 so Gradle/Kotlin align cleanly with `JavaVersion.VERSION_25`:

```bash
export JAVA_HOME="$HOME/Applications/CLion.app/Contents/jbr/Contents/Home"

# Frontend standalone preview / typecheck / build
pnpm --dir webview dev
pnpm --dir webview typecheck
pnpm --dir webview build

# Unit tests + plugin ZIP build (build/distributions/plugin-openair-*.zip)
gradle test buildPlugin

# Fast Kotlin-only iteration (skip rebuilding unchanged webview)
gradle test buildPlugin -PskipWebviewBuild=true

# Launch sandboxed CLion 2026.3 with the plugin loaded
gradle runIde
```

Local IDE path is configured via `clionLocalPath` in `gradle.properties` (overridable in git-ignored `local.properties` or `-PclionLocalPath=...`).

## Pitfalls

- **CLion 2026.3 JCEF modularization**: JCEF lives in bundled plugin `com.intellij.modules.jcef`. Both `build.gradle.kts` (`bundledPlugin("com.intellij.modules.jcef")`) and `plugin.xml` (`<depends>com.intellij.modules.jcef</depends>`) must declare it.
- **Do not add `testFramework(TestFrameworkType.Platform)` for plain JUnit 5 tests**: it injects `com.intellij.tests.JUnit5TestSessionListener`, which fails to instantiate outside a full platform test runner.
- **Gradle 9.6+ Kotlin DSL**: use `val buildWebview = tasks.register<Exec>("buildWebview") { ... }` instead of the deprecated `by tasks.registering(...)` delegate.
- **IntelliJ API nuances**:
  - Use `AllIcons.FileTypes.Archive` (there is no `AllIcons.Actions.Archive` in 2026.3).
  - Use `JBUI.Fonts.label().asBold()` (`java.awt.Font` has no `asBold()`).
- **Kotlin stdlib & verifier compatibility**: match the Kotlin compiler/API version to CLion 2026.3's bundled `kotlin-stdlib` (`2.4.x`, avoiding Kotlin 2.5's `ThrowNoWhenBranchMatchedExceptionKt` intrinsic), and keep `jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)` so IntelliJ Plugin Verifier does not flag synthetic default-interface stubs.
- **Kotlin 2.4 `when (subject)`**: do not write boolean expressions like `v != null` inside a `when (v)` branch (raises `CONFUSING_BRANCH_CONDITION_ERROR`); use `null -> Unit` and `else -> ...`.
- **Shortcuts**: keep `FocusComposerAction` (`Cmd+L` / `Ctrl+L`) and `CycleThoughtLevelAction` (`Alt+T`) enabled only when an `OpenAirChatEditor` tab is selected so CLion's editor shortcuts are never hijacked.
