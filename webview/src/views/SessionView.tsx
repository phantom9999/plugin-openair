import { memo, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { onHostMessage, requestHost, sendToHost } from "../bridge/client";
import type {
  AgentChange,
  AgentEntry,
  AgentImage,
  AgentTask,
  InitPayload,
  ProviderSnapshot,
  UiSettings,
} from "../bridge/types";
import { ChangesDrawer } from "../components/ChangesDrawer";
import { ComposerInput, extractReferencedFiles } from "../components/ComposerInput";
import { ConfigPickers } from "../components/ConfigPickers";
import { ContextMeter } from "../components/ContextMeter";
import {
  formatDurationShort,
  groupConversationRows,
  summarizeProcess,
  type IndexedEntry,
} from "../components/conversationRows";
import { ElicitationCard } from "../components/ElicitationCard";
import { FindBar } from "../components/FindBar";
import { Icon } from "../components/Icons";
import { Markdown } from "../components/Markdown";
import { PermissionCard } from "../components/PermissionCard";
import { PlanCard } from "../components/PlanCard";
import { SubagentCard } from "../components/SubagentCard";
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

function isIgnoredWarning(entry: AgentEntry): boolean {
  if (entry.type !== "notice" && !(entry.type === "error" && entry.warning)) return false;
  const text = `${entry.title ?? ""}\n${entry.description ?? ""}\n${entry.message ?? ""}`;
  return (
    text.includes("auto-mode-classifier-billing") ||
    text.includes("no longer charge for classifier requests")
  );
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

const EntryRow = memo(function EntryRow({
  taskId,
  entry,
  idx,
  isLast,
  busy,
  readOnly,
  defaultThinkingOpen,
  defaultToolExpanded,
  matchClass,
  onOpenSubagent,
  onFork,
  onRollback,
}: {
  taskId: string;
  entry: AgentEntry;
  idx: number;
  isLast: boolean;
  busy: boolean;
  readOnly: boolean;
  defaultThinkingOpen: boolean;
  defaultToolExpanded: boolean;
  matchClass?: string;
  onOpenSubagent: (id: string, title: string) => void;
  onFork: (idx: number) => void;
  onRollback: (idx: number) => void;
}) {
  const [copied, setCopied] = useState(false);

  const copyMarkdown = () => {
    void navigator.clipboard?.writeText(entry.text ?? "").then(() => {
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1200);
    });
  };

  let content = null;
  switch (entry.type) {
    case "user":
      content = (
        <div className="oa-msg-user-wrap">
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
          {!readOnly && (
            <div className="oa-msg-actions oa-msg-actions-right">
              <button
                type="button"
                className="oa-action-link"
                onClick={() => onRollback(idx)}
                title="编辑并回滚到此处"
              >
                <Icon name="undo" size={12} />
                <span>编辑并回滚</span>
              </button>
            </div>
          )}
        </div>
      );
      break;
    case "thought":
      content = (
        <ThinkingFold
          text={entry.text ?? ""}
          streaming={busy && isLast}
          defaultOpen={defaultThinkingOpen}
        />
      );
      break;
    case "agent":
      content = (
        <div className="oa-agent-message">
          <Markdown text={entry.text ?? ""} />
          {!busy && (
            <div className="oa-msg-actions">
              <button type="button" className="oa-action-link" onClick={copyMarkdown}>
                <Icon name={copied ? "check" : "copy"} size={12} />
                <span>{copied ? "已复制" : "复制"}</span>
              </button>
              {!readOnly && (
                <button type="button" className="oa-action-link" onClick={() => onFork(idx)}>
                  <Icon name="branch" size={12} />
                  <span>创建分支</span>
                </button>
              )}
            </div>
          )}
        </div>
      );
      break;
    case "tool":
      content = <ToolCard entry={entry} defaultExpanded={defaultToolExpanded} />;
      break;
    case "plan":
      content = <PlanCard entry={entry} />;
      break;
    case "permission":
      content = <PermissionCard taskId={taskId} entry={entry} />;
      break;
    case "subagent":
      content = <SubagentCard entry={entry} onOpen={onOpenSubagent} />;
      break;
    case "elicitation":
      content = <ElicitationCard taskId={taskId} entry={entry} />;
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
        <div className={`oa-banner ${entry.warning ? "oa-banner-warn" : "oa-banner-err"}`}>
          {entry.message}
        </div>
      );
      break;
  }

  if (!content) return null;
  return (
    <div
      data-entry-idx={idx}
      className={`oa-entry-row ${matchClass ?? ""}`}
      style={entry.type === "user" ? { display: "flex", justifyContent: "flex-end" } : undefined}
    >
      {content}
    </div>
  );
});

function buildProcessSummary(items: IndexedEntry[]): { label: string; failed: number; took: string | null; running: boolean; currentLabel: string | null } {
  const s = summarizeProcess(items);
  const parts: string[] = [];
  if (s.thoughts > 0) parts.push("已思考");
  if (s.reads > 0) parts.push(`读取 ${s.reads}`);
  if (s.searches > 0) parts.push(`搜索 ${s.searches}`);
  if (s.edits > 0) parts.push(`编辑 ${s.edits}`);
  if (s.execs > 0) parts.push(`命令 ${s.execs}`);
  if (s.fetches > 0) parts.push(`抓取 ${s.fetches}`);
  if (s.plans > 0) parts.push("计划");
  if (s.otherTools > 0) parts.push(`工具 ${s.otherTools}`);
  return {
    label: parts.join(" · ") || `${items.length} 个步骤`,
    failed: s.failed,
    took: formatDurationShort(s.totalMs),
    running: s.running,
    currentLabel: s.currentLabel,
  };
}

const ProcessGroup = memo(function ProcessGroup({
  taskId,
  items,
  lastEntryIdx,
  busy,
  readOnly,
  defaultThinkingOpen,
  defaultToolExpanded,
  hasActiveMatch,
  matchedSet,
  activeMatchEntry,
  onOpenSubagent,
  onFork,
  onRollback,
}: {
  taskId: string;
  items: IndexedEntry[];
  lastEntryIdx: number;
  busy: boolean;
  readOnly: boolean;
  defaultThinkingOpen: boolean;
  defaultToolExpanded: boolean;
  hasActiveMatch: boolean;
  matchedSet: Set<number>;
  activeMatchEntry: number;
  onOpenSubagent: (id: string, title: string) => void;
  onFork: (idx: number) => void;
  onRollback: (idx: number) => void;
}) {
  const summary = useMemo(() => buildProcessSummary(items), [items]);
  const [manualOpen, setManualOpen] = useState<boolean | null>(null);
  const isLive = busy && (summary.running || items[items.length - 1]?.index === lastEntryIdx);
  const isOpen = hasActiveMatch || (manualOpen ?? isLive);

  return (
    <details
      className={`oa-process-group ${isLive ? "oa-process-live" : ""}`}
      open={isOpen}
      onToggle={(e) => {
        const next = (e.currentTarget as HTMLDetailsElement).open;
        if (!hasActiveMatch && next !== isOpen) {
          setManualOpen(next);
        }
      }}
    >
      <summary className="oa-process-summary">
        <Icon name="chevron-right" size={12} className="oa-chevron" />
        {isLive && <span className="oa-spinner oa-spinner-sm" />}
        <span className={`oa-process-label ${isLive ? "oa-shimmer" : ""}`}>
          {isLive && summary.currentLabel ? summary.currentLabel : summary.label}
        </span>
        {summary.failed > 0 && (
          <span className="oa-process-failed">{summary.failed} 失败</span>
        )}
        {!isLive && summary.took && (
          <span className="oa-tool-meta oa-process-time">{summary.took}</span>
        )}
      </summary>
      <div className="oa-process-body">
        {items.map(({ index, entry }) => {
          const matchClass =
            index === activeMatchEntry
              ? "oa-entry-match-active"
              : matchedSet.has(index)
                ? "oa-entry-match"
                : undefined;
          return (
            <EntryRow
              key={entry.id ?? entry.permissionId ?? entry.elicitationId ?? entry.subagentId ?? index}
              taskId={taskId}
              entry={entry}
              idx={index}
              isLast={index === lastEntryIdx}
              busy={busy}
              readOnly={readOnly}
              defaultThinkingOpen={defaultThinkingOpen}
              defaultToolExpanded={defaultToolExpanded}
              matchClass={matchClass}
              onOpenSubagent={onOpenSubagent}
              onFork={onFork}
              onRollback={onRollback}
            />
          );
        })}
      </div>
    </details>
  );
});

export function SessionView({
  init,
  providers,
  task,
  entries,
  changes,
  uiSettings,
  onChangesUpdated,
}: {
  init: InitPayload;
  providers: ProviderSnapshot[];
  task: AgentTask | null;
  entries: AgentEntry[];
  changes: AgentChange[];
  uiSettings: UiSettings;
  onChangesUpdated: (next: AgentChange[]) => void;
}) {
  const [draft, setDraft] = useState("");
  const [images, setImages] = useState<AgentImage[]>([]);
  const [stickToBottom, setStickToBottom] = useState(true);
  const [showChanges, setShowChanges] = useState(false);
  const [findOpen, setFindOpen] = useState(false);
  const [findQuery, setFindQuery] = useState("");
  const [findIdx, setFindIdx] = useState(0);
  const [activeSubagent, setActiveSubagent] = useState<{ id: string; title: string } | null>(null);
  const [subagentEntries, setSubagentEntries] = useState<AgentEntry[]>([]);
  const [applyStatus, setApplyStatus] = useState<string | null>(null);
  const streamRef = useRef<HTMLDivElement>(null);
  const changesAnchorRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!showChanges) return;
    const onMouseDown = (e: MouseEvent) => {
      if (changesAnchorRef.current && !changesAnchorRef.current.contains(e.target as Node)) {
        setShowChanges(false);
      }
    };
    document.addEventListener("mousedown", onMouseDown);
    return () => document.removeEventListener("mousedown", onMouseDown);
  }, [showChanges]);

  const busy = task
    ? task.status === "starting" || task.status === "running" || task.status === "needsInput"
    : false;

  const providerName = useMemo(() => {
    const id = task?.provider;
    if (!id) return "Agent";
    return providers.find((p) => p.id === id)?.name ?? id;
  }, [providers, task?.provider]);

  useEffect(() => {
    if (!activeSubagent || !task) return;
    return onHostMessage((msg) => {
      if (
        msg.type === "subagentEntriesUpdated" &&
        msg.payload.taskId === task.id &&
        msg.payload.subagentId === activeSubagent.id
      ) {
        setSubagentEntries(msg.payload.entries);
      }
    });
  }, [activeSubagent, task]);

  const handleOpenSubagent = useCallback(
    (subId: string, title: string) => {
      if (!task) return;
      setActiveSubagent({ id: subId, title });
      setSubagentEntries([]);
      void requestHost<AgentEntry[]>((id) => ({
        type: "getSubagentEntries",
        id,
        taskId: task.id,
        subagentId: subId,
      }))
        .then((list) => setSubagentEntries(list))
        .catch(() => {});
    },
    [task],
  );

  const handleFork = useCallback(
    (idx: number) => {
      if (!task) return;
      void requestHost((id) => ({ type: "forkTask", id, taskId: task.id, entryIndex: idx })).catch(
        (err) => console.error("forkTask failed:", err),
      );
    },
    [task],
  );

  const handleRollback = useCallback(
    (idx: number) => {
      if (!task) return;
      void requestHost<{ text?: string | null }>((id) => ({
        type: "rollbackToEntry",
        id,
        taskId: task.id,
        entryIndex: idx,
      }))
        .then((res) => {
          if (res?.text) setDraft(res.text);
        })
        .catch((err) => console.error("rollbackToEntry failed:", err));
    },
    [task],
  );

  const handleApplyWorktree = () => {
    if (!task) return;
    void requestHost<{ applied: number }>((id) => ({
      type: "applyWorktree",
      id,
      taskId: task.id,
    }))
      .then((res) => {
        setApplyStatus(`已应用 ${res.applied} 个文件`);
        window.setTimeout(() => setApplyStatus(null), 2500);
      })
      .catch((err) => setApplyStatus(`应用失败：${err.message}`));
  };

  const visibleEntries = useMemo(
    () =>
      (activeSubagent ? subagentEntries : entries).filter(
        (e) => !isIgnoredWarning(e) && !(uiSettings.thinkingDisplay === "hidden" && e.type === "thought"),
      ),
    [activeSubagent, subagentEntries, entries, uiSettings.thinkingDisplay],
  );

  const matchedIndices = useMemo(() => {
    const q = findQuery.trim().toLowerCase();
    if (!q) return [];
    const out: number[] = [];
    visibleEntries.forEach((e, idx) => {
      if (entrySearchText(e).includes(q)) out.push(idx);
    });
    return out;
  }, [visibleEntries, findQuery]);

  const matchedSet = useMemo(() => new Set(matchedIndices), [matchedIndices]);

  const rows = useMemo(
    () => groupConversationRows(visibleEntries, uiSettings.toolCallsDisplay !== "expanded"),
    [visibleEntries, uiSettings.toolCallsDisplay],
  );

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
  }, [visibleEntries, stickToBottom]);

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

  const lastEntryIdx = visibleEntries.length - 1;
  const canAttachImages = task.capabilities?.images !== false;

  return (
    <div className={`oa-shell ${uiSettings.fitWindowWidth ? "oa-fit-width" : ""}`}>
      <header className="oa-header">
        <div className="oa-header-left">
          <span className="oa-badge oa-badge-accent">{providerName}</span>
          <span className="oa-header-title" title={task.cwd}>
            {task.title}
          </span>
          {task.isolation === "worktree" && (
            <button
              type="button"
              className="oa-badge"
              title={`Worktree: ${task.cwd}（点击复制路径）`}
              onClick={() => void navigator.clipboard?.writeText(task.cwd)}
            >
              WT · {task.branch ?? "worktree"}
            </button>
          )}
          <span className={`oa-badge oa-status-pill-${task.status}`}>
            {statusLabel(task.status)}
          </span>
        </div>
        <div className="oa-header-right">
          {task.isolation === "worktree" && !busy && (
            <button type="button" className="oa-btn" onClick={handleApplyWorktree}>
              {applyStatus ?? (task.applied ? "重新应用改动" : "应用到主工作区")}
            </button>
          )}
          <div ref={changesAnchorRef} className="oa-changes-anchor">
            <button
              type="button"
              className={`oa-btn oa-changes-trigger ${showChanges ? "oa-changes-trigger-open" : ""}`}
              aria-expanded={showChanges}
              aria-haspopup="dialog"
              onClick={() => setShowChanges((v) => !v)}
            >
              <Icon name="diff" size={13} />
              <span>更改</span>
              {changes.length > 0 && <span className="oa-changes-count">{changes.length}</span>}
            </button>
            {showChanges && (
              <ChangesDrawer
                taskId={task.id}
                changes={changes}
                onChangesUpdated={onChangesUpdated}
                onAttachFile={(path) => {
                  setDraft((prev) => (prev.trim().length > 0 ? `${prev.trimEnd()} @${path} ` : `@${path} `));
                }}
                onClose={() => setShowChanges(false)}
              />
            )}
          </div>
          <span className="oa-badge">{init.projectName}</span>
          <button
            type="button"
            className="oa-btn"
            onClick={() => sendToHost({ type: "openNewTask" })}
          >
            <Icon name="plus" size={13} />
            <span>New Task</span>
          </button>
        </div>
      </header>

      {activeSubagent && (
        <div className="oa-subagent-bar">
          <button
            type="button"
            className="oa-btn oa-btn-ghost"
            onClick={() => setActiveSubagent(null)}
          >
            <Icon name="arrow-left" size={13} />
            <span>返回主会话</span>
          </button>
          <span className="oa-header-title">Subagent · {activeSubagent.title}</span>
        </div>
      )}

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
          <div className={`oa-stream-inner ${findOpen ? "oa-finding" : ""}`}>
            {rows.map((row) => {
              if (row.kind === "process") {
                const hasMatch = row.entries.some((it) => matchedSet.has(it.index));
                return (
                  <ProcessGroup
                    key={`proc-${row.index}`}
                    taskId={task.id}
                    items={row.entries}
                    lastEntryIdx={lastEntryIdx}
                    busy={busy}
                    readOnly={Boolean(activeSubagent)}
                    defaultThinkingOpen={uiSettings.thinkingDisplay === "expanded"}
                    defaultToolExpanded={uiSettings.expandToolOutput}
                    hasActiveMatch={hasMatch}
                    matchedSet={matchedSet}
                    activeMatchEntry={activeMatchEntry}
                    onOpenSubagent={handleOpenSubagent}
                    onFork={handleFork}
                    onRollback={handleRollback}
                  />
                );
              }
              const { index: idx, entry } = row;
              const matchClass =
                idx === activeMatchEntry
                  ? "oa-entry-match-active"
                  : matchedSet.has(idx)
                    ? "oa-entry-match"
                    : undefined;
              return (
                <EntryRow
                  key={entry.id ?? entry.permissionId ?? entry.elicitationId ?? entry.subagentId ?? idx}
                  taskId={task.id}
                  entry={entry}
                  idx={idx}
                  isLast={idx === lastEntryIdx}
                  busy={busy}
                  readOnly={Boolean(activeSubagent)}
                  defaultThinkingOpen={uiSettings.thinkingDisplay === "expanded"}
                  defaultToolExpanded={uiSettings.expandToolOutput}
                  matchClass={matchClass}
                  onOpenSubagent={handleOpenSubagent}
                  onFork={handleFork}
                  onRollback={handleRollback}
                />
              );
            })}

            {!activeSubagent && task.status === "failed" && (
              <div className="oa-working-row">
                <button
                  type="button"
                  className="oa-btn"
                  onClick={() => sendToHost({ type: "retryLastTurn", taskId: task.id })}
                >
                  重试上一条消息
                </button>
              </div>
            )}

            {busy && !activeSubagent && (
              <div className="oa-working-row">
                <span className="oa-spinner oa-spinner-sm" />
                <span className="oa-shimmer">
                  {task.status === "starting"
                    ? "正在启动 Agent 会话…"
                    : task.status === "needsInput"
                      ? "等待你处理输入或权限请求…"
                      : "正在思考与执行…"}
                </span>
              </div>
            )}
          </div>
        </main>
      </div>

      {!stickToBottom && (
        <button type="button" className="oa-scroll-btn" onClick={scrollToBottom}>
          <Icon name="arrow-down" size={13} />
          <span>回到底部</span>
        </button>
      )}

      {!activeSubagent ? (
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
            rows={1}
            disabled={task.status === "archived"}
            canAttachImages={canAttachImages}
            sendWith={uiSettings.sendWith}
            placeholder={
              busy
                ? "继续输入将加入队列…"
                : "回复智能体"
            }
            onSubmit={handleSend}
            toolbarLeft={
              <ConfigPickers
                options={task.config}
                disabled={task.status === "archived"}
                onChange={(optionId, value) =>
                  sendToHost({ type: "setTaskConfig", taskId: task.id, optionId, value })
                }
              />
            }
            toolbarRight={
              <>
                {uiSettings.showContextUsage && (
                  <ContextMeter usage={task.usage} showCost={uiSettings.showCost} />
                )}
                {busy && (
                  <button
                    type="button"
                    className="oa-send-btn oa-stop-btn"
                    aria-label="停止"
                    title="停止当前回合"
                    onClick={() => sendToHost({ type: "stopTurn", taskId: task.id })}
                  >
                    <Icon name="stop" size={11} />
                  </button>
                )}
                <button
                  type="button"
                  className="oa-send-btn"
                  aria-label={busy ? "排队发送" : "发送"}
                  title={
                    busy
                      ? `排队发送 (${uiSettings.sendWith === "mod-enter" ? "⌘/Ctrl+Enter" : "Enter"})`
                      : `发送 (${uiSettings.sendWith === "mod-enter" ? "⌘/Ctrl+Enter" : "Enter"})`
                  }
                  disabled={(!draft.trim() && images.length === 0) || task.status === "archived"}
                  onClick={handleSend}
                >
                  <Icon name="arrow-up" size={14} />
                </button>
              </>
            }
          />
        </footer>
      ) : (
        <footer className="oa-composer-wrap">
          <div className="oa-hint" style={{ textAlign: "center" }}>
            Subagent 子会话为只读视图，指令由主会话 Agent 下发。
          </div>
        </footer>
      )}
    </div>
  );
}
