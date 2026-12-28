import { useEffect, useMemo, useState } from "react";
import { requestHost, sendToHost } from "../bridge/client";
import type { AgentConfigChoice, InitPayload, ProviderSnapshot } from "../bridge/types";
import { ConfigPickers } from "../components/ConfigPickers";

export function HomeView({
  init,
  providers,
}: {
  init: InitPayload;
  providers: ProviderSnapshot[];
}) {
  const [selectedId, setSelectedId] = useState<string>(() => {
    return providers.find((p) => p.installed)?.id ?? providers[0]?.id ?? "claude-acp";
  });
  const [prompt, setPrompt] = useState("");
  const [choicesByProvider, setChoicesByProvider] = useState<Record<string, Record<string, string>>>({});
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const selected = useMemo(
    () => providers.find((p) => p.id === selectedId) ?? providers[0],
    [providers, selectedId],
  );

  useEffect(() => {
    if (selected?.installed && selected.config.length === 0 && !selected.discovering && !selected.error) {
      sendToHost({ type: "discoverModels", providerId: selected.id, force: false });
    }
  }, [selected?.id, selected?.installed]);

  const effectiveConfig = useMemo(() => {
    if (!selected) return [];
    const overrides = choicesByProvider[selected.id] ?? {};
    return selected.config.map((opt) => ({
      ...opt,
      current: overrides[opt.id] ?? opt.current,
    }));
  }, [selected, choicesByProvider]);

  const handleOptionChange = (optionId: string, value: string) => {
    if (!selected) return;
    setChoicesByProvider((prev) => ({
      ...prev,
      [selected.id]: {
        ...(prev[selected.id] ?? {}),
        [optionId]: value,
      },
    }));
  };

  const handleStart = async () => {
    const trimmed = prompt.trim();
    if (!trimmed || !selected || submitting) return;
    setSubmitting(true);
    setError(null);
    const configChoices: AgentConfigChoice[] = Object.entries(
      choicesByProvider[selected.id] ?? {},
    ).map(([id, value]) => ({ id, value }));
    try {
      await requestHost((id) => ({
        type: "createTask",
        id,
        providerId: selected.id,
        text: trimmed,
        config: configChoices,
      }));
      setPrompt("");
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="oa-home">
      <div className="oa-home-inner">
        <div>
          <h1 className="oa-home-title">新建任务</h1>
          <p className="oa-home-sub">
            项目：<strong>{init.projectName}</strong>
            {init.projectPath ? ` · ${init.projectPath}` : ""}
          </p>
        </div>

        <div className="oa-harness-grid" role="radiogroup" aria-label="选择 Harness">
          {providers.map((p) => (
            <button
              key={p.id}
              type="button"
              className="oa-harness-card"
              data-selected={selected?.id === p.id}
              role="radio"
              aria-checked={selected?.id === p.id}
              onClick={() => setSelectedId(p.id)}
            >
              <div className="oa-harness-top">
                <span className="oa-harness-name">{p.name}</span>
                <span className={`oa-dot ${p.installed ? "oa-dot-ok" : "oa-dot-err"}`} />
              </div>
              <span className="oa-harness-desc">{p.command}</span>
              <div className="oa-harness-meta">
                {p.protocol && <span className="oa-badge oa-badge-accent">{p.protocol}</span>}
                {p.agentVersion && <span className="oa-badge">v{p.agentVersion}</span>}
                {!p.installed && <span className="oa-badge oa-badge-warn">未检测到 CLI</span>}
              </div>
            </button>
          ))}
        </div>

        {selected && !selected.installed && (
          <div className="oa-banner oa-banner-warn">
            未在 PATH 中找到 <code>{selected.command.split(" ")[0]}</code>。{selected.loginHint}
          </div>
        )}

        {selected?.error && (
          <div className="oa-banner oa-banner-err">{selected.error}</div>
        )}

        <div className="oa-composer">
          <textarea
            className="oa-textarea"
            rows={4}
            placeholder="描述你想让 Agent 完成的任务（Enter 发送，Shift+Enter 换行）…"
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                void handleStart();
              }
            }}
          />
          <div className="oa-composer-footer">
            <div className="oa-composer-tools">
              <ConfigPickers
                options={effectiveConfig}
                disabled={submitting}
                onChange={handleOptionChange}
              />
              {selected && (
                <button
                  type="button"
                  className="oa-btn oa-btn-ghost"
                  disabled={selected.discovering || !selected.installed}
                  onClick={() =>
                    sendToHost({ type: "discoverModels", providerId: selected.id, force: true })
                  }
                >
                  {selected.discovering ? "探测中…" : "刷新模型"}
                </button>
              )}
            </div>
            <button
              type="button"
              className="oa-btn oa-btn-primary"
              disabled={!prompt.trim() || submitting || !selected?.installed}
              onClick={() => void handleStart()}
            >
              {submitting ? "启动中…" : "开始任务"}
            </button>
          </div>
        </div>

        {error && <div className="oa-banner oa-banner-err">{error}</div>}
      </div>
    </div>
  );
}
