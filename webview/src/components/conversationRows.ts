import type { AgentEntry } from "../bridge/types";

export interface IndexedEntry {
  index: number;
  entry: AgentEntry;
}

export type ConversationRow =
  | { kind: "entry"; index: number; entry: AgentEntry }
  | { kind: "process"; index: number; entries: IndexedEntry[] };

/**
 * Consecutive reasoning, plan updates, and tool calls without inline diffs
 * fold together into a quiet collapsible process row, mirroring OpenIDEA's
 * conversationRows.ts.
 */
export function isProcessEntry(entry: AgentEntry): boolean {
  if (entry.type === "thought") return true;
  if (entry.type === "plan") return true;
  if (entry.type === "tool") {
    return !(entry.diffs && entry.diffs.length > 0);
  }
  return false;
}

export function groupConversationRows(entries: AgentEntry[], group = true): ConversationRow[] {
  if (!group) {
    return entries.map((entry, index) => ({ kind: "entry", index, entry }));
  }

  const rows: ConversationRow[] = [];
  let run: IndexedEntry[] = [];

  const flush = () => {
    if (run.length > 1) {
      rows.push({ kind: "process", index: run[0].index, entries: run });
    } else if (run.length === 1) {
      rows.push({ kind: "entry", index: run[0].index, entry: run[0].entry });
    }
    run = [];
  };

  entries.forEach((entry, index) => {
    if (isProcessEntry(entry)) {
      run.push({ index, entry });
    } else {
      flush();
      rows.push({ kind: "entry", index, entry });
    }
  });
  flush();
  return rows;
}

export interface ProcessSummaryStats {
  thoughts: number;
  plans: number;
  reads: number;
  edits: number;
  searches: number;
  execs: number;
  fetches: number;
  otherTools: number;
  failed: number;
  running: boolean;
  totalMs: number | null;
  currentLabel: string | null;
}

export function summarizeProcess(entries: IndexedEntry[]): ProcessSummaryStats {
  let thoughts = 0;
  let plans = 0;
  let reads = 0;
  let edits = 0;
  let searches = 0;
  let execs = 0;
  let fetches = 0;
  let otherTools = 0;
  let failed = 0;
  let running = false;
  let minStart: number | null = null;
  let maxEnd: number | null = null;
  let currentLabel: string | null = null;

  for (const { entry } of entries) {
    if (entry.type === "thought") {
      thoughts++;
    } else if (entry.type === "plan") {
      plans++;
    } else if (entry.type === "tool") {
      switch (entry.kind) {
        case "read":
          reads++;
          break;
        case "edit":
        case "delete":
        case "move":
          edits++;
          break;
        case "search":
          searches++;
          break;
        case "execute":
          execs++;
          break;
        case "fetch":
          fetches++;
          break;
        default:
          otherTools++;
          break;
      }
      if (entry.status === "failed") failed++;
      if (entry.status === "running" || entry.status === "pending") {
        running = true;
        currentLabel = entry.description || entry.title || entry.command || "执行工具…";
      }
      if (typeof entry.startedMs === "number") {
        minStart = minStart == null ? entry.startedMs : Math.min(minStart, entry.startedMs);
      }
      if (typeof entry.endedMs === "number") {
        maxEnd = maxEnd == null ? entry.endedMs : Math.max(maxEnd, entry.endedMs);
      }
    }
  }

  return {
    thoughts,
    plans,
    reads,
    edits,
    searches,
    execs,
    fetches,
    otherTools,
    failed,
    running,
    totalMs: minStart != null && maxEnd != null && maxEnd >= minStart ? maxEnd - minStart : null,
    currentLabel,
  };
}

export function formatDurationShort(ms?: number | null): string | null {
  if (ms == null || ms < 0) return null;
  if (ms < 1000) return `${ms}ms`;
  if (ms < 60000) return `${(ms / 1000).toFixed(ms < 10000 ? 1 : 0)}s`;
  const m = Math.floor(ms / 60000);
  const s = Math.round((ms % 60000) / 1000);
  return s > 0 ? `${m}m ${s}s` : `${m}m`;
}
