import { useState } from "react";
import { sendToHost } from "../bridge/client";
import type { AgentEntry, AgentToolDiff } from "../bridge/types";
import { AnsiText } from "./AnsiText";

const KIND_LABELS: Record<string, string> = {
  read: "READ",
  edit: "EDIT",
  delete: "DEL",
  move: "MOVE",
  search: "SEARCH",
  execute: "RUN",
  fetch: "FETCH",
  think: "THINK",
};

function statusLabel(status?: string | null): string {
  switch (status) {
    case "pending":
      return "等待中";
    case "running":
      return "运行中…";
    case "completed":
      return "已完成";
    case "failed":
      return "失败";
    default:
      return "";
  }
}

function formatDuration(start?: number | null, end?: number | null): string | null {
  if (!start || !end || end < start) return null;
  const ms = end - start;
  if (ms < 1000) return `${ms}ms`;
  return `${(ms / 1000).toFixed(1)}s`;
}

function DiffBlock({ diff }: { diff: AgentToolDiff }) {
  return (
    <div className="oa-diff">
      <div className="oa-diff-header">
        <button
          type="button"
          className="oa-file-link"
          onClick={() => sendToHost({ type: "openFile", path: diff.path, line: 1 })}
        >
          {diff.path}
        </button>
        <span className="oa-diff-stat">
          {diff.added > 0 && <span className="oa-diff-add-num">+{diff.added}</span>}
          {diff.removed > 0 && <span className="oa-diff-del-num">-{diff.removed}</span>}
        </span>
      </div>
      {diff.patch && (
        <pre className="oa-diff-body">
          {diff.patch.split("\n").map((line, i) => {
            const cls = line.startsWith("+")
              ? "oa-diff-line-add"
              : line.startsWith("-")
                ? "oa-diff-line-del"
                : "oa-diff-line-ctx";
            return (
              <div key={i} className={cls}>
                {line || " "}
              </div>
            );
          })}
        </pre>
      )}
    </div>
  );
}

export function ToolCard({ entry }: { entry: AgentEntry }) {
  const hasDetails = Boolean(
    entry.command || entry.output || (entry.diffs && entry.diffs.length > 0),
  );
  const [expanded, setExpanded] = useState(
    () => Boolean(entry.diffs && entry.diffs.length > 0),
  );
  const kind = entry.kind ?? "other";
  const badge = KIND_LABELS[kind] ?? kind.toUpperCase();
  const title = entry.description || entry.title || entry.command || "Tool call";
  const took = formatDuration(entry.startedMs, entry.endedMs);

  return (
    <div className={`oa-tool-card oa-tool-${entry.status ?? "pending"}`}>
      <div
        className="oa-tool-row"
        role={hasDetails ? "button" : undefined}
        tabIndex={hasDetails ? 0 : undefined}
        onClick={() => hasDetails && setExpanded((v) => !v)}
        onKeyDown={(e) => {
          if (hasDetails && (e.key === "Enter" || e.key === " ")) {
            e.preventDefault();
            setExpanded((v) => !v);
          }
        }}
      >
        <div className="oa-tool-left">
          <span className="oa-tool-kind">{badge}</span>
          <span className="oa-tool-title">{title}</span>
        </div>
        <div className="oa-tool-right">
          {took && <span className="oa-tool-meta">{took}</span>}
          <span className={`oa-tool-status oa-status-${entry.status ?? "pending"}`}>
            {statusLabel(entry.status)}
          </span>
          {hasDetails && <span className="oa-tool-chevron">{expanded ? "▾" : "▸"}</span>}
        </div>
      </div>

      {entry.locations && entry.locations.length > 0 && (
        <div className="oa-tool-locs">
          {entry.locations.slice(0, 4).map((loc) => (
            <button
              key={loc}
              type="button"
              className="oa-file-link"
              onClick={(e) => {
                e.stopPropagation();
                sendToHost({ type: "openFile", path: loc, line: 1 });
              }}
            >
              {loc}
            </button>
          ))}
        </div>
      )}

      {expanded && hasDetails && (
        <div className="oa-tool-details">
          {entry.command && <pre className="oa-tool-cmd">$ {entry.command}</pre>}
          {entry.diffs && entry.diffs.map((d) => <DiffBlock key={d.path} diff={d} />)}
          {entry.output && (
            <pre className="oa-tool-output">
              <AnsiText text={entry.output} />
            </pre>
          )}
        </div>
      )}
    </div>
  );
}
