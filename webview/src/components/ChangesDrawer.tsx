import { useEffect, useState } from "react";
import { requestHost, sendToHost } from "../bridge/client";
import type { AgentChange } from "../bridge/types";
import { Icon } from "./Icons";

export function ChangesDrawer({
  taskId,
  changes,
  onChangesUpdated,
  onAttachFile,
  onClose,
}: {
  taskId: string;
  changes: AgentChange[];
  onChangesUpdated: (next: AgentChange[]) => void;
  onAttachFile: (path: string) => void;
  onClose: () => void;
}) {
  const [confirmPath, setConfirmPath] = useState<string | null>(null);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        onClose();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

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
    <div className="oa-changes-drawer" role="dialog" aria-label="变更文件">
      <div className="oa-changes-section-title">文件</div>
      {changes.length === 0 ? (
        <div className="oa-changes-empty">当前会话尚未记录文件改动。</div>
      ) : (
        <div className="oa-changes-list">
          {changes.map((ch) => (
            <div key={ch.path} className="oa-change-row">
              <div className="oa-change-info">
                <Icon name="file" size={15} className="oa-change-file-icon" />
                <button
                  type="button"
                  className="oa-change-path"
                  title={ch.path}
                  onClick={() => sendToHost({ type: "openFile", path: ch.path, line: 1 })}
                >
                  {ch.path}
                </button>
                {(ch.added > 0 || ch.removed > 0) && (
                  <span className="oa-diff-stat oa-change-stat">
                    {ch.added > 0 && <span className="oa-diff-add-num">+{ch.added}</span>}
                    {ch.removed > 0 && <span className="oa-diff-del-num">-{ch.removed}</span>}
                  </span>
                )}
              </div>
              <div className="oa-change-actions">
                {ch.canRollback && confirmPath === ch.path ? (
                  <>
                    <button
                      type="button"
                      className="oa-btn oa-btn-danger oa-change-confirm-btn"
                      onClick={() => void handleRollback(ch.path)}
                    >
                      确认回滚
                    </button>
                    <button
                      type="button"
                      className="oa-btn oa-btn-ghost oa-change-confirm-btn"
                      onClick={() => setConfirmPath(null)}
                    >
                      取消
                    </button>
                  </>
                ) : (
                  <>
                    <button
                      type="button"
                      className="oa-change-icon-btn"
                      aria-label="查看 Diff"
                      title="查看 Diff"
                      onClick={() => sendToHost({ type: "openDiff", taskId, path: ch.path })}
                    >
                      <Icon name="diff" size={14} />
                    </button>
                    <button
                      type="button"
                      className="oa-change-icon-btn"
                      aria-label="添加到输入框"
                      title="添加到输入框"
                      onClick={() => onAttachFile(ch.path)}
                    >
                      <Icon name="plus" size={14} />
                    </button>
                    {ch.canRollback && (
                      <button
                        type="button"
                        className="oa-change-icon-btn"
                        aria-label="回滚文件"
                        title="回滚文件"
                        onClick={() => setConfirmPath(ch.path)}
                      >
                        <Icon name="undo" size={14} />
                      </button>
                    )}
                  </>
                )}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
