import type {
  AgentChange,
  AgentEntry,
  AgentTask,
  HostToWebMessage,
  InitPayload,
  ProjectFileMatch,
  ProviderSnapshot,
  ThemeTokens,
  UiSettings,
  WebToHostMessage,
} from "./types";

export const DEFAULT_UI_SETTINGS: UiSettings = {
  sendWith: "enter",
  toolCallsDisplay: "grouped",
  thinkingDisplay: "auto",
  expandToolOutput: false,
  fitWindowWidth: false,
  showContextUsage: true,
  showCost: false,
};

type Listener = (msg: HostToWebMessage) => void;

const listeners = new Set<Listener>();
const pending = new Map<
  string,
  { resolve: (value: unknown) => void; reject: (reason?: unknown) => void }
>();

let seq = 0;
let readySent = false;

export function applyThemeTokens(theme: ThemeTokens): void {
  const root = document.documentElement;
  root.dataset.theme = theme.isDark ? "dark" : "light";
  root.style.setProperty("--oa-bg", theme.bg);
  root.style.setProperty("--oa-surface", theme.surface);
  root.style.setProperty("--oa-surface-hover", theme.surfaceHover);
  root.style.setProperty("--oa-border", theme.border);
  root.style.setProperty("--oa-fg", theme.fg);
  root.style.setProperty("--oa-fg-muted", theme.fgMuted);
  root.style.setProperty("--oa-accent", theme.accent);
  root.style.setProperty("--oa-accent-fg", theme.accentFg);
  root.style.setProperty("--oa-code-bg", theme.codeBg);
  root.style.setProperty("--oa-font", theme.fontFamily);
  root.style.setProperty("--oa-mono", theme.monoFontFamily);
  root.style.setProperty("--oa-font-size", `${theme.fontSize}px`);
}

function handleHostMessage(msg: HostToWebMessage): void {
  if (msg.type === "init") {
    applyThemeTokens(msg.payload.theme);
  } else if (msg.type === "theme") {
    applyThemeTokens(msg.payload);
  } else if (msg.type === "response") {
    const entry = pending.get(msg.id);
    if (entry) {
      pending.delete(msg.id);
      if (msg.ok) {
        entry.resolve(msg.result);
      } else {
        entry.reject(new Error(msg.error ?? "Unknown host error"));
      }
    }
  }
  for (const listener of listeners) {
    listener(msg);
  }
}

function postRaw(msg: WebToHostMessage): void {
  const raw = JSON.stringify(msg);
  if (window.__openAirSend) {
    window.__openAirSend(raw);
    return;
  }
  handleMockMessage(msg);
}

const MOCK_PROVIDERS: ProviderSnapshot[] = [
  {
    id: "claude-acp",
    name: "Claude Code",
    command: "claude-agent-acp",
    installed: true,
    loginHint: "Run `claude auth login` in a terminal.",
    agentVersion: "0.97.0",
    protocol: "ACP v2",
    discovering: false,
    commands: [{ name: "plan", description: "Plan before editing" }],
    config: [
      {
        id: "model",
        name: "Model",
        category: "model",
        current: "claude-sonnet-4-6",
        via: "option",
        values: [
          { value: "claude-sonnet-4-6", name: "Sonnet 4.6" },
          { value: "claude-opus-4-6", name: "Opus 4.6" },
        ],
      },
      {
        id: "mode",
        name: "Mode",
        category: "mode",
        current: "default",
        via: "option",
        values: [
          { value: "default", name: "Ask for approval" },
          { value: "acceptEdits", name: "Accept edits" },
          { value: "plan", name: "Plan" },
        ],
      },
    ],
  },
  {
    id: "codex-acp",
    name: "Codex",
    command: "codex-acp",
    installed: true,
    loginHint: "Run `codex login` in a terminal.",
    agentVersion: "2.3.0",
    protocol: "ACP v1",
    discovering: false,
    commands: [],
    config: [],
  },
  {
    id: "antigravity-acp",
    name: "Google Antigravity",
    command: "agy acp",
    installed: true,
    loginHint: "Run `agy login` in a terminal.",
    agentVersion: "1.5.32",
    protocol: "ACP v1",
    discovering: false,
    commands: [],
    config: [],
  },
];

function handleMockMessage(msg: WebToHostMessage): void {
  if (msg.type === "ready") {
    const dark = window.matchMedia?.("(prefers-color-scheme: dark)").matches ?? false;
    const mockTask: AgentTask = {
      id: "mock-1",
      title: "Preview: Refactor CMake targets",
      provider: "claude-acp",
      model: "claude-sonnet-4-6",
      status: "ready",
      cwd: "/path/to/demo-cpp",
      config: MOCK_PROVIDERS[0].config,
      commands: MOCK_PROVIDERS[0].commands,
      usage: { used: 18400, size: 200000 },
      queue: [],
      capabilities: { images: true, fork: false, loadSession: true },
      pinned: false,
      unread: false,
      createdMs: Date.now() - 60_000,
      updatedMs: Date.now(),
    };
    const mockEntries: AgentEntry[] = [
      { type: "user", text: "请检查 src/main.cpp 并补充错误处理", sentMs: Date.now() - 40_000 },
      { type: "thought", text: "先读取 CMakeLists.txt 和 src/main.cpp 确认构建方式。", startedMs: Date.now() - 38_000 },
      {
        type: "tool",
        id: "t1",
        title: "Edit src/main.cpp",
        kind: "edit",
        status: "completed",
        locations: ["src/main.cpp"],
        diffs: [
          {
            path: "src/main.cpp",
            added: 2,
            removed: 1,
            patch: " int main() {\n-  return run();\n+  if (!init()) return 1;\n+  return run();\n }",
          },
        ],
      },
      {
        type: "plan",
        items: [
          { content: "读取 CMakeLists.txt", status: "completed" },
          { content: "在 main.cpp 增加 init() 返回值检查", status: "completed" },
        ],
      },
      {
        type: "agent",
        text: "已修改 `src/main.cpp:2`，在调用 `run()` 前增加了初始化返回值检查：\n\n```cpp\nif (!init()) return 1;\nreturn run();\n```",
      },
    ];
    const mockChanges: AgentChange[] = [
      { path: "src/main.cpp", status: "modified", added: 2, removed: 1, canRollback: true },
    ];
    const mockInit: InitPayload = {
      tabKind: window.location.hash === "#new" ? "newTask" : "session",
      taskId: mockTask.id,
      title: mockTask.title,
      projectName: "demo-cpp",
      projectPath: "/path/to/demo-cpp",
      providers: MOCK_PROVIDERS,
      task: window.location.hash === "#new" ? null : mockTask,
      entries: window.location.hash === "#new" ? null : mockEntries,
      changes: window.location.hash === "#new" ? [] : mockChanges,
      gitInfo: { isGit: true, currentBranch: "main", branches: ["main", "develop"] },
      settings: DEFAULT_UI_SETTINGS,
      theme: dark
        ? {
            isDark: true,
            bg: "#1e1f22",
            surface: "#2b2d30",
            surfaceHover: "#393b40",
            border: "#3e4046",
            fg: "#dfe1e5",
            fgMuted: "#9da0a8",
            accent: "#3574f0",
            accentFg: "#ffffff",
            codeBg: "#1a1b1e",
            fontFamily: "Inter, -apple-system, BlinkMacSystemFont, sans-serif",
            monoFontFamily: "JetBrains Mono, ui-monospace, monospace",
            fontSize: 13,
          }
        : {
            isDark: false,
            bg: "#f5f6f8",
            surface: "#ffffff",
            surfaceHover: "#eef0f4",
            border: "#dfe2e7",
            fg: "#1f2328",
            fgMuted: "#6b7280",
            accent: "#3574f0",
            accentFg: "#ffffff",
            codeBg: "#f2f4f7",
            fontFamily: "Inter, -apple-system, BlinkMacSystemFont, sans-serif",
            monoFontFamily: "JetBrains Mono, ui-monospace, monospace",
            fontSize: 13,
          },
    };
    window.setTimeout(() => handleHostMessage({ type: "init", payload: mockInit }), 20);
  } else if (msg.type === "searchFiles") {
    const sample: ProjectFileMatch[] = [
      { path: "CMakeLists.txt", name: "CMakeLists.txt" },
      { path: "src/main.cpp", name: "main.cpp" },
      { path: "src/parser.hpp", name: "parser.hpp" },
    ].filter((f) => f.path.toLowerCase().includes(msg.query.toLowerCase()));
    handleHostMessage({ type: "response", id: msg.id, ok: true, result: sample });
  } else if (msg.type === "rollbackFile") {
    handleHostMessage({ type: "response", id: msg.id, ok: true, result: [] });
  } else if (msg.type === "createTask" || msg.type === "sendMessage") {
    handleHostMessage({ type: "response", id: msg.id, ok: true, result: { ok: true } });
  }
}

export function installBridge(): void {
  window.__openAirReceive = (rawJson: string) => {
    try {
      const msg = JSON.parse(rawJson) as HostToWebMessage;
      handleHostMessage(msg);
    } catch (err) {
      console.error("Failed to parse OpenAir host message:", err);
    }
  };

  window.__openAirHostReady = () => {
    if (!readySent) {
      readySent = true;
      postRaw({ type: "ready" });
    }
  };

  if (window.__openAirSend) {
    window.__openAirHostReady();
  } else {
    window.setTimeout(() => {
      if (!readySent && !window.__openAirSend) {
        readySent = true;
        postRaw({ type: "ready" });
      }
    }, 80);
  }
}

export function onHostMessage(listener: Listener): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function sendToHost(msg: WebToHostMessage): void {
  postRaw(msg);
}

export function requestHost<T = unknown>(
  makeMsg: (id: string) => WebToHostMessage,
): Promise<T> {
  const id = `req-${++seq}`;
  return new Promise<T>((resolve, reject) => {
    pending.set(id, {
      resolve: (v) => resolve(v as T),
      reject,
    });
    postRaw(makeMsg(id));
    window.setTimeout(() => {
      if (pending.has(id)) {
        pending.delete(id);
        reject(new Error(`Host request ${id} timed out`));
      }
    }, 15_000);
  });
}
