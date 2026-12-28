import { sendToHost } from "../bridge/client";
import type { AgentEntry } from "../bridge/types";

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

  return (
    <div className={`oa-permission-card ${answered ? "oa-permission-done" : ""}`}>
      <div className="oa-permission-head">
        <span className="oa-permission-title">
          {answered ? "权限请求已处理" : "需要你的批准"}
        </span>
        {answered && <span className="oa-badge">{entry.chosen}</span>}
      </div>
      <div className="oa-permission-desc">{entry.title}</div>
      {entry.command && <pre className="oa-tool-cmd">$ {entry.command}</pre>}
      {!answered && (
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
          <button type="button" className="oa-btn" onClick={() => answer(null)}>
            取消
          </button>
        </div>
      )}
    </div>
  );
}
