import { useEffect, useRef, useState } from "react";
import { onHostMessage, requestHost, sendToHost } from "../bridge/client";
import type { InitPayload, PingResult, StreamChunkPayload } from "../bridge/types";

type TimelineItem =
  | { id: string; role: "user"; text: string }
  | {
      id: string;
      role: "agent";
      thinking: string;
      text: string;
      tools: Array<{ title: string; kind: string; status: "running" | "completed" }>;
      done: boolean;
    };

export function SessionView({ init }: { init: InitPayload }) {
  const [items, setItems] = useState<TimelineItem[]>([
    {
      id: "welcome-user",
      role: "user",
      text: "请验证 CLion 编辑区 Chat UI 与宿主插件之间的双向通信和主题同步。",
    },
    {
      id: "welcome-agent",
      role: "agent",
      thinking: "M0 阶段使用离线 CefSchemeHandlerFactory 加载 React 19 前端，避免暴露本地端口。",
      text: "你好！这是 OpenAir 的 M0 编辑区 Chat UI 骨架。\n\n你可以点击上方「Ping Host」验证 Request/Response 通信，或点击「模拟流式输出」验证增量流式推送。在 CLion 中切换浅色/深色主题时，此页面颜色会自动联动。",
      tools: [{ title: "verify_jcef_bridge", kind: "execute", status: "completed" }],
      done: true,
    },
  ]);
  const [draft, setDraft] = useState("");
  const [streaming, setStreaming] = useState(false);
  const [pingInfo, setPingInfo] = useState<string>("尚未 Ping Host");
  const bottomRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const off = onHostMessage((msg) => {
      if (msg.type !== "streamChunk") return;
      applyChunk(msg.payload);
    });
    return off;
  }, []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [items]);

  const applyChunk = (chunk: StreamChunkPayload) => {
    setItems((prev) => {
      const next = [...prev];
      const last = next[next.length - 1];
      let target: Extract<TimelineItem, { role: "agent" }>;
      if (last && last.role === "agent" && !last.done) {
        target = { ...last, tools: [...last.tools] };
        next[next.length - 1] = target;
      } else {
        target = {
          id: `agent-${Date.now()}-${next.length}`,
          role: "agent",
          thinking: "",
          text: "",
          tools: [],
          done: false,
        };
        next.push(target);
      }

      if (chunk.kind === "thinking" && chunk.text) {
        target.thinking += chunk.text;
      } else if (chunk.kind === "text" && chunk.text) {
        target.text += chunk.text;
      } else if (chunk.kind === "tool" && chunk.toolTitle) {
        const idx = target.tools.findIndex((t) => t.title === chunk.toolTitle);
        const toolEntry = {
          title: chunk.toolTitle,
          kind: chunk.toolKind ?? "other",
          status: chunk.toolStatus ?? "running",
        };
        if (idx >= 0) {
          target.tools[idx] = toolEntry;
        } else {
          target.tools.push(toolEntry);
        }
      } else if (chunk.kind === "done") {
        target.done = true;
        setStreaming(false);
      }
      return next;
    });
  };

  const handlePing = async () => {
    const started = performance.now();
    try {
      const res = await requestHost<PingResult>((id) => ({ type: "ping", id }));
      const elapsed = Math.round(performance.now() - started);
      setPingInfo(
        `已连接 · CLion ${res.ideVersion} · JBR ${res.jbrVersion} · ${elapsed} ms`,
      );
    } catch (err) {
      setPingInfo(`Ping 失败：${err instanceof Error ? err.message : String(err)}`);
    }
  };

  const triggerSimulate = async (promptText: string) => {
    if (streaming) return;
    setStreaming(true);
    setItems((prev) => [
      ...prev,
      { id: `user-${Date.now()}`, role: "user", text: promptText },
      {
        id: `agent-${Date.now() + 1}`,
        role: "agent",
        thinking: "",
        text: "",
        tools: [],
        done: false,
      },
    ]);
    try {
      await requestHost((id) => ({ type: "simulateStream", id, prompt: promptText }));
    } catch (err) {
      setStreaming(false);
      setItems((prev) => [
        ...prev,
        {
          id: `agent-err-${Date.now()}`,
          role: "agent",
          thinking: "",
          text: `调用 Host 失败：${err instanceof Error ? err.message : String(err)}`,
          tools: [],
          done: true,
        },
      ]);
    }
  };

  const handleSend = () => {
    const text = draft.trim();
    if (!text || streaming) return;
    setDraft("");
    void triggerSimulate(text);
  };

  return (
    <div className="oa-shell">
      <header className="oa-header">
        <div className="oa-header-left">
          <span className="oa-badge oa-badge-accent">{init.provider ?? "ACP"}</span>
          <span className="oa-header-title">{init.title}</span>
          <span className="oa-badge">{init.projectName}</span>
        </div>
        <div className="oa-header-right">
          <span className="oa-badge">
            {init.theme.isDark ? "Dark Theme" : "Light Theme"}
          </span>
          <button
            type="button"
            className="oa-btn"
            onClick={() => sendToHost({ type: "openNewTask" })}
          >
            + New Task
          </button>
        </div>
      </header>

      <div className="oa-verify-bar">
        <span>{pingInfo}</span>
        <div className="oa-verify-actions">
          <button type="button" className="oa-btn" onClick={() => void handlePing()}>
            Ping Host
          </button>
          <button
            type="button"
            className="oa-btn"
            disabled={streaming}
            onClick={() => void triggerSimulate("检查 CMakeLists.txt 并给出构建建议")}
          >
            {streaming ? "流式推送中..." : "模拟流式输出"}
          </button>
        </div>
      </div>

      <main className="oa-stream">
        <div className="oa-stream-inner">
          {items.map((item) =>
            item.role === "user" ? (
              <div key={item.id} className="oa-msg-user">
                {item.text}
              </div>
            ) : (
              <div key={item.id} className="oa-msg-agent">
                {item.thinking && (
                  <details className="oa-fold" open={!item.done}>
                    <summary>{item.done ? "思考过程（已折叠）" : "思考中..."}</summary>
                    <div className="oa-fold-body">{item.thinking}</div>
                  </details>
                )}
                {item.tools.map((tool) => (
                  <div key={tool.title} className="oa-tool-card">
                    <span>
                      [{tool.kind}] {tool.title}
                    </span>
                    <span className="oa-tool-status">
                      {tool.status === "running" ? "运行中..." : "已完成"}
                    </span>
                  </div>
                ))}
                {item.text && <div className="oa-agent-text">{item.text}</div>}
              </div>
            ),
          )}
          <div ref={bottomRef} />
        </div>
      </main>

      <footer className="oa-composer-wrap">
        <div className="oa-composer">
          <textarea
            className="oa-textarea"
            rows={2}
            placeholder="输入消息并按 Enter 或点击发送（M0 将触发模拟流式回复）..."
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
            <span className="oa-hint">
              Shift+Enter 换行 · Enter 发送 · Session ID: {init.taskId ?? "-"}
            </span>
            <button
              type="button"
              className="oa-btn oa-btn-primary"
              disabled={!draft.trim() || streaming}
              onClick={handleSend}
            >
              发送
            </button>
          </div>
        </div>
      </footer>
    </div>
  );
}
