# Changelog

All notable changes to **OpenAir** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.1] - 2027-01-01

### Added
- Multi-session **OpenAir** sidebar tool window with automatic status grouping (*Pinned*, *Needs Input*, *Failed*, *Running*, *Ready*, *Archived*), instant search, unread indicators, and context menu actions.
- Editor-area **New Task** and concurrent **Session** Chat UI tabs built with offline JCEF + React 19 (`http://openair.local/`, zero open local ports) and live CLion light/dark theme sync.
- Unified **ACP v1/v2** support for **Claude Code** (`claude-agent-acp`), **Codex** (`codex-acp`), and **AGY** (`agy acp`), including prompt-free model/effort/mode/command discovery.
- Rich timeline cards: streaming Markdown with copyable code blocks and clickable `path:line` links, collapsible thinking folds, categorized tool cards with ANSI output and inline diffs, execution plans, inline permission approvals, elicitation forms, subagent drill-down, and context usage meter.
- Deep CLion integration: `@` file mentions, `/` slash commands, clipboard image paste, **Send to OpenAir Agent** context action, native `DiffManager` comparison and single-file rollback, **Git Worktree** isolation, in-session find, fork/rollback/retry, external session import, and MCP server JSON configuration.

### Changed
- Refined plugin packaging and CLion 2026.3+ (`sinceBuild = "263"`) compatibility.
