import { useEffect, useMemo, useRef, useState } from "react";
import { requestHost, sendToHost } from "../bridge/client";
import type { AgentEntry, AgentTask, InitPayload, ProviderSnapshot } from "../bridge/types";
import { ConfigPickers } from "../components/ConfigPickers";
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

export function SessionView({
  init,
  providers,
  task,
  entries,
}: {
  init: InitPayload;
  providers: ProviderSnapshot[];
  task: AgentTask | null;
  entries: AgentEntry[];
}) {
  const [draft, setDraft] = useState("");
  const [stickToBottom, setStickToBottom] = useState(true);
  const streamRef = useRef<HTMLDivElement>(null);

  const busy = task
    ? task.status === "starting" || task.status === "running" || task.status === "needsInput"
    : false;

  const providerName = useMemo(() => {
    const id = task?.provider;
    if (!id) return "Agent";
    return providers.find((p) => p.id === id)?.name ?? id;
  }, [providers, task?.provider]);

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
    if (!text) return;
    setDraft("");
    setStickToBottom(true);
    void requestHost((id) => ({ type: "sendMessage", id, taskId: task.id, text })).catch(
      (err) => console.error("sendMessage failed:", err),
    );
  };

  if (!task) {
    return <div className="oa-loading">会话不存在或已被删除。</div>;
  }

  const lastEntryIdx = entries.length - 1;
  const usagePct =
    task.usage && task.usage.size > 0
      ? Math.min(100, Math.round((task.usage.used / task.usage.size) * 100))
      : null;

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

      <main className="oa-stream" ref={streamRef} onScroll={handleScroll}>
        <div className="oa-stream-inner">
          {entries.map((entry, idx) => {
            switch (entry.type) {
              case "user":
                return (
                  <div key={idx} className="oa-msg-user">
                    {entry.text}
                  </div>
                );
              case "thought":
                return (
                  <ThinkingFold
                    key={idx}
                    text={entry.text ?? ""}
                    streaming={busy && idx === lastEntryIdx}
                  />
                );
              case "agent":
                return (
                  <div key={idx} className="oa-agent-card">
                    <Markdown text={entry.text ?? ""} />
                  </div>
                );
              case "tool":
                return <ToolCard key={entry.id ?? idx} entry={entry} />;
              case "plan":
                return <PlanCard key={idx} entry={entry} />;
              case "permission":
                return (
                  <PermissionCard
                    key={entry.permissionId ?? idx}
                    taskId={task.id}
                    entry={entry}
                  />
                );
              case "notice":
                return (
                  <div key={idx} className="oa-notice">
                    <strong>{entry.title}</strong>
                    {entry.description ? ` · ${entry.description}` : ""}
                  </div>
                );
              case "error":
                return (
                  <div
                    key={idx}
                    className={`oa-banner ${entry.warning ? "oa-banner-warn" : "oa-banner-err"}`}
                  >
                    {entry.message}
                  </div>
                );
              default:
                return null;
            }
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

        <div className="oa-composer">
          <textarea
            className="oa-textarea"
            rows={2}
            placeholder={
              busy
                ? "Agent 正在工作，输入后将加入队列（Enter 排队，Shift+Enter 换行）…"
                : "继续提问或给出指令（Enter 发送，Shift+Enter 换行）…"
            }
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                handleSend();
              }
            }}
          />
          <div className="oa-composer-footer">
            <div className="oa-composer-tools">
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
            </div>
            <div className="oa-composer-btns">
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
                disabled={!draft.trim() || task.status === "archived"}
                onClick={handleSend}
              >
                {busy ? "排队发送" : "发送"}
              </button>
            </div>
          </div>
        </div>
      </footer>
    </div>
  );
}
