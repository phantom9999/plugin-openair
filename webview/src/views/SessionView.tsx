import { useEffect, useMemo, useRef, useState } from "react";
import { requestHost, sendToHost } from "../bridge/client";
import type {
  AgentChange,
  AgentEntry,
  AgentImage,
  AgentTask,
  InitPayload,
  ProviderSnapshot,
} from "../bridge/types";
import { ChangesDrawer } from "../components/ChangesDrawer";
import { ComposerInput, extractReferencedFiles } from "../components/ComposerInput";
import { ConfigPickers } from "../components/ConfigPickers";
import { FindBar } from "../components/FindBar";
import { Markdown } from "../components/Markdown";
import { PermissionCard } from "../components/PermissionCard";
import { PlanCard } from "../components/PlanCard";
import { ThinkingFold } from "../components/ThinkingFold";
import { ToolCard } from "../components/ToolCard";

function statusLabel(status: AgentTask["status"]): string {
  switch (status) {
    case "starting":
      return "启动中";
    case "running":
      return "运行中";
    case "needsInput":
      return "等待输入";
    case "ready":
      return "就绪";
    case "failed":
      return "失败";
    case "limited":
      return "已达限额";
    case "archived":
      return "已归档";
  }
}

function formatTokens(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}k`;
  return String(n);
}

function entrySearchText(entry: AgentEntry): string {
  return [
    entry.text,
    entry.title,
    entry.description,
    entry.command,
    entry.output,
    entry.message,
  ]
    .filter(Boolean)
    .join(" ")
    .toLowerCase();
}

export function SessionView({
  init,
  providers,
  task,
  entries,
  changes,
  onChangesUpdated,
}: {
  init: InitPayload;
  providers: ProviderSnapshot[];
  task: AgentTask | null;
  entries: AgentEntry[];
  changes: AgentChange[];
  onChangesUpdated: (next: AgentChange[]) => void;
}) {
  const [draft, setDraft] = useState("");
  const [images, setImages] = useState<AgentImage[]>([]);
  const [stickToBottom, setStickToBottom] = useState(true);
  const [showChanges, setShowChanges] = useState(false);
  const [findOpen, setFindOpen] = useState(false);
  const [findQuery, setFindQuery] = useState("");
  const [findIdx, setFindIdx] = useState(0);
  const streamRef = useRef<HTMLDivElement>(null);

  const busy = task
    ? task.status === "starting" || task.status === "running" || task.status === "needsInput"
    : false;

  const providerName = useMemo(() => {
    const id = task?.provider;
    if (!id) return "Agent";
    return providers.find((p) => p.id === id)?.name ?? id;
  }, [providers, task?.provider]);

  const matchedIndices = useMemo(() => {
    const q = findQuery.trim().toLowerCase();
    if (!q) return [];
    const out: number[] = [];
    entries.forEach((e, idx) => {
      if (entrySearchText(e).includes(q)) out.push(idx);
    });
    return out;
  }, [entries, findQuery]);

  const activeMatchEntry = matchedIndices.length > 0
    ? matchedIndices[findIdx % matchedIndices.length]
    : -1;

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "f") {
        e.preventDefault();
        setFindOpen(true);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  useEffect(() => {
    if (activeMatchEntry < 0) return;
    const node = streamRef.current?.querySelector(`[data-entry-idx="${activeMatchEntry}"]`);
    node?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, [activeMatchEntry, findIdx]);

  useEffect(() => {
    if (!stickToBottom) return;
    const el = streamRef.current;
    if (el) {
      el.scrollTop = el.scrollHeight;
    }
  }, [entries, stickToBottom]);

  const handleScroll = () => {
    const el = streamRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    setStickToBottom(distance < 48);
  };

  const scrollToBottom = () => {
    const el = streamRef.current;
    if (el) {
      el.scrollTop = el.scrollHeight;
      setStickToBottom(true);
    }
  };

  const handleSend = () => {
    if (!task) return;
    const text = draft.trim();
    if (!text && images.length === 0) return;
    const files = extractReferencedFiles(text);
    const attachedImages = images;
    setDraft("");
    setImages([]);
    setStickToBottom(true);
    void requestHost((id) => ({
      type: "sendMessage",
      id,
      taskId: task.id,
      text,
      files,
      images: attachedImages,
    })).catch((err) => console.error("sendMessage failed:", err));
  };

  if (!task) {
    return <div className="oa-loading">会话不存在或已被删除。</div>;
  }

  const lastEntryIdx = entries.length - 1;
  const usagePct =
    task.usage && task.usage.size > 0
      ? Math.min(100, Math.round((task.usage.used / task.usage.size) * 100))
      : null;
  const canAttachImages = task.capabilities?.images !== false;

  return (
    <div className="oa-shell">
      <header className="oa-header">
        <div className="oa-header-left">
          <span className="oa-badge oa-badge-accent">{providerName}</span>
          <span className="oa-header-title" title={task.cwd}>
            {task.title}
          </span>
          <span className={`oa-badge oa-status-pill-${task.status}`}>
            {statusLabel(task.status)}
          </span>
        </div>
        <div className="oa-header-right">
          <button
            type="button"
            className={`oa-btn ${showChanges ? "oa-btn-primary" : ""}`}
            onClick={() => setShowChanges((v) => !v)}
          >
            更改{changes.length > 0 ? ` (${changes.length})` : ""}
          </button>
          <span className="oa-badge">{init.projectName}</span>
          <button
            type="button"
            className="oa-btn"
            onClick={() => sendToHost({ type: "openNewTask" })}
          >
            + New Task
          </button>
        </div>
      </header>

      {findOpen && (
        <FindBar
          query={findQuery}
          onQueryChange={(q) => {
            setFindQuery(q);
            setFindIdx(0);
          }}
          matchCount={matchedIndices.length}
          currentIndex={matchedIndices.length > 0 ? findIdx % matchedIndices.length : 0}
          onPrev={() =>
            setFindIdx((i) =>
              matchedIndices.length > 0
                ? (i - 1 + matchedIndices.length) % matchedIndices.length
                : 0,
            )
          }
          onNext={() =>
            setFindIdx((i) => (matchedIndices.length > 0 ? (i + 1) % matchedIndices.length : 0))
          }
          onClose={() => {
            setFindOpen(false);
            setFindQuery("");
          }}
        />
      )}

      <div className="oa-session-body">
        <main className="oa-stream" ref={streamRef} onScroll={handleScroll}>
          <div className="oa-stream-inner">
            {entries.map((entry, idx) => {
              const isActiveMatch = idx === activeMatchEntry;
              const isMatched = matchedIndices.includes(idx);
              const cls = isActiveMatch
                ? "oa-entry-match-active"
                : isMatched
                  ? "oa-entry-match"
                  : "";
              let content = null;
              switch (entry.type) {
                case "user":
                  content = (
                    <div className="oa-msg-user">
                      {entry.images && entry.images.length > 0 && (
                        <div className="oa-image-strip">
                          {entry.images.map((img, i) => (
                            <img
                              key={i}
                              className="oa-msg-image"
                              src={`data:${img.mimeType};base64,${img.data}`}
                              alt={img.name ?? "image"}
                            />
                          ))}
                        </div>
                      )}
                      {entry.text && <div>{entry.text}</div>}
                      {entry.attachments && entry.attachments.length > 0 && (
                        <div className="oa-user-files">
                          {entry.attachments.map((f) => (
                            <button
                              key={f}
                              type="button"
                              className="oa-file-link"
                              onClick={() => sendToHost({ type: "openFile", path: f, line: 1 })}
                            >
                              @{f}
                            </button>
                          ))}
                        </div>
                      )}
                    </div>
                  );
                  break;
                case "thought":
                  content = (
                    <ThinkingFold
                      text={entry.text ?? ""}
                      streaming={busy && idx === lastEntryIdx}
                    />
                  );
                  break;
                case "agent":
                  content = (
                    <div className="oa-agent-card">
                      <Markdown text={entry.text ?? ""} />
                    </div>
                  );
                  break;
                case "tool":
                  content = <ToolCard entry={entry} />;
                  break;
                case "plan":
                  content = <PlanCard entry={entry} />;
                  break;
                case "permission":
                  content = <PermissionCard taskId={task.id} entry={entry} />;
                  break;
                case "notice":
                  content = (
                    <div className="oa-notice">
                      <strong>{entry.title}</strong>
                      {entry.description ? ` · ${entry.description}` : ""}
                    </div>
                  );
                  break;
                case "error":
                  content = (
                    <div
                      className={`oa-banner ${entry.warning ? "oa-banner-warn" : "oa-banner-err"}`}
                    >
                      {entry.message}
                    </div>
                  );
                  break;
              }
              return content ? (
                <div
                  key={entry.id ?? entry.permissionId ?? idx}
                  data-entry-idx={idx}
                  className={cls || undefined}
                  style={entry.type === "user" ? { display: "flex", justifyContent: "flex-end" } : undefined}
                >
                  {content}
                </div>
              ) : null;
            })}

            {busy && (
              <div className="oa-working-row">
                <span className="oa-spinner" />
                <span>
                  {task.status === "starting"
                    ? "正在启动 Agent 会话…"
                    : task.status === "needsInput"
                      ? "等待你批准权限请求…"
                      : "正在思考与执行…"}
                </span>
              </div>
            )}
          </div>
        </main>

        {showChanges && (
          <ChangesDrawer
            taskId={task.id}
            changes={changes}
            onChangesUpdated={onChangesUpdated}
            onClose={() => setShowChanges(false)}
          />
        )}
      </div>

      {!stickToBottom && (
        <button type="button" className="oa-scroll-btn" onClick={scrollToBottom}>
          ↓ 回到底部
        </button>
      )}

      <footer className="oa-composer-wrap">
        {task.queue.length > 0 && (
          <div className="oa-queue-list">
            {task.queue.map((q) => (
              <div key={q.id} className="oa-queue-item">
                <span className="oa-queue-text" title={q.text}>
                  排队中：{q.text}
                </span>
                <div className="oa-queue-actions">
                  <button
                    type="button"
                    className="oa-btn oa-btn-ghost"
                    onClick={() =>
                      sendToHost({ type: "sendQueuedNow", taskId: task.id, queueId: q.id })
                    }
                  >
                    立即发送
                  </button>
                  <button
                    type="button"
                    className="oa-btn oa-btn-ghost"
                    onClick={() =>
                      sendToHost({ type: "removeQueued", taskId: task.id, queueId: q.id })
                    }
                  >
                    移除
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}

        <ComposerInput
          value={draft}
          onChange={setDraft}
          images={images}
          onImagesChange={setImages}
          commands={task.commands}
          rows={2}
          disabled={task.status === "archived"}
          canAttachImages={canAttachImages}
          placeholder={
            busy
              ? "Agent 正在工作，输入后将加入队列（@ 引用文件，/ 命令）…"
              : "继续提问或给出指令（@ 引用文件，/ 命令，Cmd+F 查找）…"
          }
          onSubmit={handleSend}
          toolbarLeft={
            <>
              <ConfigPickers
                options={task.config}
                disabled={task.status === "archived"}
                onChange={(optionId, value) =>
                  sendToHost({ type: "setTaskConfig", taskId: task.id, optionId, value })
                }
              />
              {task.usage && usagePct !== null && (
                <span
                  className="oa-hint"
                  title={`上下文窗口：${task.usage.used} / ${task.usage.size} tokens`}
                >
                  {formatTokens(task.usage.used)} / {formatTokens(task.usage.size)} ({usagePct}%)
                </span>
              )}
            </>
          }
          toolbarRight={
            <>
              {busy && (
                <button
                  type="button"
                  className="oa-btn"
                  onClick={() => sendToHost({ type: "stopTurn", taskId: task.id })}
                >
                  停止
                </button>
              )}
              <button
                type="button"
                className="oa-btn oa-btn-primary"
                disabled={(!draft.trim() && images.length === 0) || task.status === "archived"}
                onClick={handleSend}
              >
                {busy ? "排队发送" : "发送"}
              </button>
            </>
          }
        />
      </footer>
    </div>
  );
}
