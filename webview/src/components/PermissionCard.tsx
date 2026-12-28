import { sendToHost } from "../bridge/client";
import type { AgentEntry } from "../bridge/types";
import { Icon } from "./Icons";

export function PermissionCard({
  taskId,
  entry,
}: {
  taskId: string;
  entry: AgentEntry;
}) {
  const permId = entry.permissionId ?? 0;
  const options = entry.options ?? [];
  const answered = Boolean(entry.chosen);

  const answer = (optionId: string | null) => {
    sendToHost({
      type: "answerPermission",
      taskId,
      permissionId: permId,
      optionId,
    });
  };

  if (answered) {
    return (
      <div className="oa-permission-resolved">
        <Icon name="shield" size={13} className="oa-tool-icon" />
        <span className="oa-permission-resolved-title">{entry.title}</span>
        <span className="oa-tool-meta">{entry.chosen}</span>
      </div>
    );
  }

  return (
    <div className="oa-permission-card">
      <div className="oa-permission-head">
        <Icon name="shield" size={14} className="oa-permission-icon" />
        <span>需要你的批准</span>
      </div>
      <div className="oa-permission-desc">{entry.title}</div>
      {entry.command && <pre className="oa-tool-cmd">$ {entry.command}</pre>}
      <div className="oa-permission-actions">
        {options.map((opt) => {
          const isAllow = opt.kind.startsWith("allow");
          return (
            <button
              key={opt.id}
              type="button"
              className={`oa-btn ${isAllow ? "oa-btn-primary" : ""}`}
              onClick={() => answer(opt.id)}
            >
              {opt.name}
            </button>
          );
        })}
        <button type="button" className="oa-btn oa-btn-ghost" onClick={() => answer(null)}>
          取消
        </button>
      </div>
    </div>
  );
}
