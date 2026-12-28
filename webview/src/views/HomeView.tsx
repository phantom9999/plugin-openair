import { useState } from "react";
import { sendToHost } from "../bridge/client";
import type { InitPayload } from "../bridge/types";

const HARNESSES = [
  {
    id: "claude-acp",
    name: "Claude Code",
    cmd: "npx claude-agent-acp",
    protocol: "ACP v2",
  },
  {
    id: "codex-acp",
    name: "Codex",
    cmd: "npx codex-acp",
    protocol: "ACP v1/v2",
  },
  {
    id: "antigravity-acp",
    name: "AGY",
    cmd: "agy acp",
    protocol: "ACP v1",
  },
] as const;

export function HomeView({ init }: { init: InitPayload }) {
  const [selected, setSelected] = useState<string>("claude-acp");
  const [prompt, setPrompt] = useState("");

  const handleStart = () => {
    const trimmed = prompt.trim();
    const title = trimmed
      ? trimmed.slice(0, 32)
      : `${HARNESSES.find((h) => h.id === selected)?.name ?? "Agent"} Demo`;
    const taskId = `demo-${Date.now()}`;
    sendToHost({
      type: "openSession",
      taskId,
      title,
      provider: selected,
    });
  };

  return (
    <div className="oa-home">
      <div className="oa-home-inner">
        <div>
          <h1 className="oa-home-title">OpenAir</h1>
          <p className="oa-home-sub">
            当前项目：<strong>{init.projectName}</strong>
            {init.projectPath ? ` · ${init.projectPath}` : ""}
          </p>
        </div>

        <div className="oa-harness-grid" role="radiogroup" aria-label="选择 Harness">
          {HARNESSES.map((h) => (
            <button
              key={h.id}
              type="button"
              className="oa-harness-card"
              data-selected={selected === h.id}
              role="radio"
              aria-checked={selected === h.id}
              onClick={() => setSelected(h.id)}
            >
              <span className="oa-harness-name">{h.name}</span>
              <span className="oa-harness-desc">{h.cmd}</span>
              <span className="oa-badge oa-badge-accent" style={{ alignSelf: "flex-start", marginTop: 4 }}>
                {h.protocol}（M1 接入）
              </span>
            </button>
          ))}
        </div>

        <div className="oa-composer">
          <textarea
            className="oa-textarea"
            rows={3}
            placeholder="输入任务描述（M0 阶段点击下方按钮将打开演示 Session Tab）..."
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && (e.metaKey || e.ctrlKey)) {
                e.preventDefault();
                handleStart();
              }
            }}
          />
          <div className="oa-composer-footer">
            <span className="oa-hint">M0 脚手架 · 编辑区 JCEF 双向通信验证</span>
            <button type="button" className="oa-btn oa-btn-primary" onClick={handleStart}>
              创建演示会话
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
