import { useState } from "react";
import { requestHost, sendToHost } from "../bridge/client";
import type { AgentChange } from "../bridge/types";

export function ChangesDrawer({
  taskId,
  changes,
  onChangesUpdated,
  onClose,
}: {
  taskId: string;
  changes: AgentChange[];
  onChangesUpdated: (next: AgentChange[]) => void;
  onClose: () => void;
}) {
  const [confirmPath, setConfirmPath] = useState<string | null>(null);

  const handleRollback = async (path: string) => {
    try {
      const updated = await requestHost<AgentChange[]>((id) => ({
        type: "rollbackFile",
        id,
        taskId,
        path,
      }));
      setConfirmPath(null);
      onChangesUpdated(updated);
    } catch (err) {
      console.error("rollbackFile failed:", err);
    }
  };

  return (
    <aside className="oa-changes-drawer">
      <div className="oa-changes-head">
        <strong>变更文件 ({changes.length})</strong>
        <button type="button" className="oa-btn oa-btn-ghost" onClick={onClose}>
          关闭
        </button>
      </div>
      {changes.length === 0 ? (
        <div className="oa-changes-empty">当前会话尚未记录文件改动。</div>
      ) : (
        <div className="oa-changes-list">
          {changes.map((ch) => (
            <div key={ch.path} className="oa-change-row">
              <div className="oa-change-info">
                <span className={`oa-change-badge oa-change-${ch.status}`}>
                  {ch.status === "added" ? "A" : ch.status === "deleted" ? "D" : "M"}
                </span>
                <button
                  type="button"
                  className="oa-file-link oa-change-path"
                  title={ch.path}
                  onClick={() => sendToHost({ type: "openFile", path: ch.path, line: 1 })}
                >
                  {ch.path}
                </button>
                <span className="oa-diff-stat">
                  {ch.added > 0 && <span className="oa-diff-add-num">+{ch.added}</span>}
                  {ch.removed > 0 && <span className="oa-diff-del-num">-{ch.removed}</span>}
                </span>
              </div>
              <div className="oa-change-actions">
                <button
                  type="button"
                  className="oa-btn oa-btn-ghost"
                  onClick={() => sendToHost({ type: "openDiff", taskId, path: ch.path })}
                >
                  Diff
                </button>
                {ch.canRollback &&
                  (confirmPath === ch.path ? (
                    <>
                      <button
                        type="button"
                        className="oa-btn oa-btn-danger"
                        onClick={() => void handleRollback(ch.path)}
                      >
                        确认回滚
                      </button>
                      <button
                        type="button"
                        className="oa-btn oa-btn-ghost"
                        onClick={() => setConfirmPath(null)}
                      >
                        取消
                      </button>
                    </>
                  ) : (
                    <button
                      type="button"
                      className="oa-btn oa-btn-ghost"
                      onClick={() => setConfirmPath(ch.path)}
                    >
                      回滚
                    </button>
                  ))}
              </div>
            </div>
          ))}
        </div>
      )}
    </aside>
  );
}
