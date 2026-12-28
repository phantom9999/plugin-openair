import type { AgentEntry } from "../bridge/types";
import { Icon } from "./Icons";

function subagentStatusLabel(status?: string | null): string {
  switch (status) {
    case "running":
      return "运行中";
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
  const running = entry.subagentStatus === "running";
  const failed = entry.subagentStatus === "failed";

  return (
    <button
      type="button"
      className="oa-subagent-row"
      onClick={() => id && onOpen(id, title)}
    >
      <div className="oa-subagent-top">
        <span className="oa-tool-lead">
          {running ? (
            <span className="oa-spinner oa-spinner-sm" />
          ) : (
            <Icon name="subagent" size={13} className="oa-tool-icon" />
          )}
        </span>
        <span className={`oa-tool-title ${running ? "oa-shimmer" : ""}`}>{title}</span>
        <span className="oa-tool-tail">
          {typeof entry.toolsCount === "number" && entry.toolsCount > 0 && (
            <span className="oa-tool-meta">{entry.toolsCount} 次工具</span>
          )}
          <span
            className={`oa-tool-meta ${
              running ? "oa-status-running" : failed ? "oa-status-failed" : ""
            }`}
          >
            {subagentStatusLabel(entry.subagentStatus)}
          </span>
          <Icon name="chevron-right" size={12} />
        </span>
      </div>
      {(entry.activity || entry.description) && (
        <div className="oa-subagent-desc">{entry.activity || entry.description}</div>
      )}
    </button>
  );
}
