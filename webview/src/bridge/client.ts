import type {
  HostToWebMessage,
  InitPayload,
  StreamChunkPayload,
  ThemeTokens,
  WebToHostMessage,
} from "./types";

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
  // Standalone browser preview fallback (`pnpm dev`).
  handleMockMessage(msg);
}

function handleMockMessage(msg: WebToHostMessage): void {
  if (msg.type === "ready") {
    const dark = window.matchMedia?.("(prefers-color-scheme: dark)").matches ?? false;
    const mockInit: InitPayload = {
      tabKind: window.location.hash === "#new" ? "newTask" : "session",
      taskId: "mock-session-1",
      provider: "claude-acp",
      title: "Preview Session",
      projectName: "demo-cpp-project",
      projectPath: "/path/to/demo-cpp-project",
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
  } else if (msg.type === "ping") {
    window.setTimeout(() => {
      handleHostMessage({
        type: "response",
        id: msg.id,
        ok: true,
        result: {
          ideVersion: "Browser Preview",
          jbrVersion: "N/A",
          serverTime: new Date().toISOString(),
        },
      });
    }, 30);
  } else if (msg.type === "simulateStream") {
    const chunks: StreamChunkPayload[] = [
      { kind: "thinking", text: "正在分析当前 CMake 工程结构与通信链路..." },
      { kind: "tool", toolTitle: "Read CMakeLists.txt", toolKind: "read", toolStatus: "running" },
      { kind: "tool", toolTitle: "Read CMakeLists.txt", toolKind: "read", toolStatus: "completed" },
      { kind: "text", text: "已收到消息：「" + msg.prompt + "」。\n" },
      { kind: "text", text: "当前为浏览器预览模式（未接入 JCEF Host）。" },
      { kind: "done" },
    ];
    chunks.forEach((chunk, i) => {
      window.setTimeout(
        () => handleHostMessage({ type: "streamChunk", payload: chunk }),
        120 * (i + 1),
      );
    });
    handleHostMessage({ type: "response", id: msg.id, ok: true, result: { started: true } });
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
    // Allow JCEF onLoadEnd a brief chance to inject `__openAirSend` before falling back in browser dev.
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
    }, 10_000);
  });
}
