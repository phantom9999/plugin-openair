import { useEffect, useState } from "react";
import { sendToHost } from "../bridge/client";
import type { AgentEntry, AgentToolDiff } from "../bridge/types";
import { AnsiText } from "./AnsiText";
import { formatDurationShort } from "./conversationRows";
import { Icon, toolKindIcon } from "./Icons";

function basename(path: string): string {
  const clean = path.replace(/\\/g, "/");
  const idx = clean.lastIndexOf("/");
  return idx >= 0 ? clean.slice(idx + 1) : clean;
}

function renderTitleWithLink(title: string, locations?: string[] | null) {
  const firstLoc = locations?.[0];
  if (!firstLoc) return <span className="oa-tool-title">{title}</span>;
  const name = basename(firstLoc);
  const idx = name ? title.lastIndexOf(name) : -1;
  if (idx < 0) return <span className="oa-tool-title">{title}</span>;

  const before = title.slice(0, idx);
  const from = Math.max(before.lastIndexOf(" "), before.lastIndexOf("\t")) + 1;
  const after = title.slice(idx + name.length);
  const endOffset = after.search(/[\s),;]/);
  const to = endOffset < 0 ? title.length : idx + name.length + endOffset;
  const linkText = title.slice(from, to);

  return (
    <span className="oa-tool-title">
      {title.slice(0, from)}
      <button
        type="button"
        className="oa-tool-path"
        title={firstLoc}
        onClick={(e) => {
          e.stopPropagation();
          sendToHost({ type: "openFile", path: firstLoc, line: 1 });
        }}
      >
        {linkText}
      </button>
      {title.slice(to)}
    </span>
  );
}

function DiffBlock({ diff }: { diff: AgentToolDiff }) {
  return (
    <div className="oa-diff">
      <div className="oa-diff-header">
        <button
          type="button"
          className="oa-diff-file"
          onClick={() => sendToHost({ type: "openFile", path: diff.path, line: 1 })}
          title={`在 CLion 中打开 ${diff.path}`}
        >
          <Icon name="file" size={12} />
          <span>{diff.path}</span>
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
                : line.startsWith("@@")
                  ? "oa-diff-line-hunk"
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

export function ToolCard({
  entry,
  defaultExpanded = false,
}: {
  entry: AgentEntry;
  defaultExpanded?: boolean;
}) {
  const hasDiffs = Boolean(entry.diffs && entry.diffs.length > 0);
  const hasDetails = Boolean(entry.command || entry.output || hasDiffs);
  const [expanded, setExpanded] = useState(() => hasDiffs || defaultExpanded);

  useEffect(() => {
    if (defaultExpanded && hasDetails) {
      setExpanded(true);
    }
  }, [defaultExpanded, hasDetails]);
  const title = entry.description || entry.title || entry.command || "Tool call";
  const running = entry.status === "running" || entry.status === "pending";
  const failed = entry.status === "failed";
  const durationMs =
    typeof entry.startedMs === "number" &&
    typeof entry.endedMs === "number" &&
    entry.endedMs >= entry.startedMs
      ? entry.endedMs - entry.startedMs
      : null;
  const took = formatDurationShort(durationMs);

  const totalAdded = entry.diffs?.reduce((sum, d) => sum + d.added, 0) ?? 0;
  const totalRemoved = entry.diffs?.reduce((sum, d) => sum + d.removed, 0) ?? 0;

  return (
    <div
      className={`oa-tool-entry ${failed ? "oa-tool-failed" : ""} ${expanded ? "oa-tool-open" : ""}`}
    >
      <div
        className={`oa-tool-row ${hasDetails ? "oa-tool-clickable" : ""}`}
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
        <span className="oa-tool-lead">
          {running ? (
            <span className="oa-spinner oa-spinner-sm" />
          ) : (
            <Icon
              name={failed ? "error" : toolKindIcon(entry.kind)}
              size={13}
              className="oa-tool-icon"
            />
          )}
        </span>

        {running ? (
          <span className="oa-tool-title oa-shimmer">{title}</span>
        ) : (
          renderTitleWithLink(title, entry.locations)
        )}

        <span className="oa-tool-tail">
          {hasDiffs && (totalAdded > 0 || totalRemoved > 0) && (
            <span className="oa-tool-diff-stat">
              {totalAdded > 0 && <span className="oa-diff-add-num">+{totalAdded}</span>}
              {totalRemoved > 0 && <span className="oa-diff-del-num">-{totalRemoved}</span>}
            </span>
          )}
          {failed && <span className="oa-tool-fail-label">失败</span>}
          {took && <span className="oa-tool-meta">{took}</span>}
          {hasDetails && <Icon name="chevron-right" size={12} className="oa-chevron" />}
        </span>
      </div>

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
