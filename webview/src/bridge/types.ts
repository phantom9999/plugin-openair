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

export type AgentStatus =
  | "starting"
  | "running"
  | "needsInput"
  | "ready"
  | "failed"
  | "limited"
  | "archived";

export interface AgentConfigValue {
  value: string;
  name: string;
  description?: string | null;
}

export interface AgentConfigOption {
  id: string;
  name: string;
  description?: string | null;
  category?: string | null;
  current?: string | null;
  defaultValue?: string | null;
  values: AgentConfigValue[];
  via: "option" | "mode" | "model";
  isBoolean?: boolean;
}

export interface AgentConfigChoice {
  id: string;
  value: string;
}

export interface AgentCommand {
  name: string;
  description: string;
  hint?: string | null;
  source?: string;
}

export interface AgentCost {
  amount: number;
  currency: string;
}

export interface AgentUsage {
  used: number;
  size: number;
  cost?: AgentCost | null;
}

export interface AgentCapabilities {
  images: boolean;
  fork: boolean;
  loadSession: boolean;
  embeddedContext?: boolean;
}

export interface AgentImage {
  mimeType: string;
  data: string;
  name?: string | null;
}

export interface AgentChange {
  path: string;
  status: "added" | "modified" | "deleted" | string;
  added: number;
  removed: number;
  canRollback: boolean;
}

export interface ProjectFileMatch {
  path: string;
  name: string;
}

export interface AgentQueued {
  id: string;
  text: string;
}

export type AgentToolStatus = "pending" | "running" | "completed" | "failed";

export interface AgentToolDiff {
  path: string;
  added: number;
  removed: number;
  patch?: string | null;
}

export interface AgentPlanItem {
  content: string;
  status: string;
}

export interface AgentPermissionOption {
  id: string;
  name: string;
  kind: string;
}

export interface AgentEntry {
  type: "user" | "agent" | "thought" | "tool" | "plan" | "permission" | "notice" | "error";
  text?: string | null;
  attachments?: string[] | null;
  images?: AgentImage[] | null;
  sentMs?: number | null;
  doneMs?: number | null;
  startedMs?: number | null;
  id?: string | null;
  title?: string | null;
  kind?: string | null;
  status?: AgentToolStatus | null;
  locations?: string[] | null;
  output?: string | null;
  diffs?: AgentToolDiff[] | null;
  endedMs?: number | null;
  command?: string | null;
  description?: string | null;
  items?: AgentPlanItem[] | null;
  explanation?: string | null;
  permissionId?: number | null;
  options?: AgentPermissionOption[] | null;
  chosen?: string | null;
  severity?: string | null;
  message?: string | null;
  warning?: boolean | null;
}

export interface AgentTask {
  id: string;
  title: string;
  provider: string;
  model?: string | null;
  status: AgentStatus;
  cwd: string;
  remoteSessionId?: string | null;
  config: AgentConfigOption[];
  commands: AgentCommand[];
  usage?: AgentUsage | null;
  queue: AgentQueued[];
  capabilities: AgentCapabilities;
  error?: string | null;
  pinned: boolean;
  unread: boolean;
  createdMs: number;
  updatedMs: number;
}

export interface ProviderSnapshot {
  id: string;
  name: string;
  command: string;
  installed: boolean;
  loginHint: string;
  agentVersion?: string | null;
  protocol?: string | null;
  config: AgentConfigOption[];
  commands: AgentCommand[];
  discovering: boolean;
  error?: string | null;
}

export interface InitPayload {
  tabKind: TabKind;
  taskId?: string | null;
  title: string;
  projectName: string;
  projectPath: string;
  theme: ThemeTokens;
  providers: ProviderSnapshot[];
  task?: AgentTask | null;
  entries?: AgentEntry[] | null;
  changes?: AgentChange[] | null;
}

export type WebToHostMessage =
  | { type: "ready" }
  | { type: "refreshProviders" }
  | { type: "discoverModels"; providerId: string; force: boolean }
  | { type: "searchFiles"; id: string; query: string }
  | {
      type: "createTask";
      id: string;
      providerId: string;
      text: string;
      config: AgentConfigChoice[];
      files?: string[];
      images?: AgentImage[];
    }
  | {
      type: "sendMessage";
      id: string;
      taskId: string;
      text: string;
      files?: string[];
      images?: AgentImage[];
    }
  | { type: "stopTurn"; taskId: string }
  | { type: "answerPermission"; taskId: string; permissionId: number; optionId: string | null }
  | { type: "setTaskConfig"; taskId: string; optionId: string; value: string }
  | { type: "removeQueued"; taskId: string; queueId: string }
  | { type: "sendQueuedNow"; taskId: string; queueId: string }
  | { type: "openFile"; path: string; line?: number | null }
  | { type: "openDiff"; taskId: string; path: string }
  | { type: "rollbackFile"; id: string; taskId: string; path: string }
  | { type: "openSettings" }
  | { type: "openNewTask" }
  | { type: "openSession"; taskId: string };

export type HostToWebMessage =
  | { type: "init"; payload: InitPayload }
  | { type: "theme"; payload: ThemeTokens }
  | { type: "providers"; payload: ProviderSnapshot[] }
  | { type: "taskUpdated"; payload: AgentTask }
  | { type: "entriesUpdated"; payload: { taskId: string; entries: AgentEntry[] } }
  | { type: "changesUpdated"; payload: { taskId: string; changes: AgentChange[] } }
  | { type: "insertContext"; payload: { snippet: string } }
  | { type: "focusComposer" }
  | { type: "cycleThoughtLevel" }
  | { type: "response"; id: string; ok: boolean; result?: unknown; error?: string };

declare global {
  interface Window {
    __openAirSend?: (rawJson: string) => void;
    __openAirReceive?: (rawJson: string) => void;
    __openAirHostReady?: () => void;
  }
}
