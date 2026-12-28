export interface ThemeTokens {
  isDark: boolean;
  bg: string;
  surface: string;
  surfaceHover: string;
  border: string;
  fg: string;
  fgMuted: string;
  accent: string;
  accentFg: string;
  codeBg: string;
  fontFamily: string;
  monoFontFamily: string;
  fontSize: number;
}

export type TabKind = "newTask" | "session";

export interface InitPayload {
  tabKind: TabKind;
  taskId?: string;
  provider?: string;
  title: string;
  projectName: string;
  projectPath: string;
  theme: ThemeTokens;
}

export interface StreamChunkPayload {
  kind: "thinking" | "text" | "tool" | "done";
  text?: string;
  toolTitle?: string;
  toolKind?: string;
  toolStatus?: "running" | "completed";
}

export interface PingResult {
  ideVersion: string;
  jbrVersion: string;
  serverTime: string;
}

export type WebToHostMessage =
  | { type: "ready" }
  | { type: "ping"; id: string }
  | { type: "simulateStream"; id: string; prompt: string }
  | { type: "openNewTask" }
  | { type: "openSession"; taskId: string; title: string; provider?: string }
  | { type: "updateTitle"; title: string };

export type HostToWebMessage =
  | { type: "init"; payload: InitPayload }
  | { type: "theme"; payload: ThemeTokens }
  | { type: "response"; id: string; ok: boolean; result?: unknown; error?: string }
  | { type: "streamChunk"; payload: StreamChunkPayload };

declare global {
  interface Window {
    __openAirSend?: (rawJson: string) => void;
    __openAirReceive?: (rawJson: string) => void;
    __openAirHostReady?: () => void;
  }
}
