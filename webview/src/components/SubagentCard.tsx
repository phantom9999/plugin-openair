import type { AgentEntry } from "../bridge/types";

function subagentStatusLabel(status?: string | null): string {
  switch (status) {
    case "running":
      return "运行中…";
    case "done":
      return "已完成";
    case "failed":
      return "失败";
    case "cancelled":
      return "已取消";
    default:
      return status ?? "";
  }
}

export function SubagentCard({
  entry,
  onOpen,
}: {
  entry: AgentEntry;
  onOpen: (subagentId: string, title: string) => void;
}) {
  const id = entry.subagentId ?? "";
  const title = entry.title || entry.description || `Subagent ${id.slice(0, 8)}`;

  return (
    <button
      type="button"
      className="oa-subagent-card"
      onClick={() => id && onOpen(id, title)}
    >
      <div className="oa-tool-row">
        <div className="oa-tool-left">
          <span className="oa-tool-kind">AGENT</span>
          <span className="oa-tool-title">{title}</span>
        </div>
        <div className="oa-tool-right">
          {typeof entry.toolsCount === "number" && entry.toolsCount > 0 && (
            <span className="oa-tool-meta">{entry.toolsCount} tools</span>
          )}
          <span
            className={`oa-tool-status ${
              entry.subagentStatus === "running"
                ? "oa-status-running"
                : entry.subagentStatus === "failed"
                  ? "oa-status-failed"
                  : ""
            }`}
          >
            {subagentStatusLabel(entry.subagentStatus)}
          </span>
          <span className="oa-tool-chevron">▸</span>
        </div>
      </div>
      {(entry.activity || entry.description) && (
        <div className="oa-subagent-desc">{entry.activity || entry.description}</div>
      )}
    </button>
  );
}
