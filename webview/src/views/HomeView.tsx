import { useEffect, useMemo, useState } from "react";
import { onHostMessage, requestHost, sendToHost } from "../bridge/client";
import type {
  AgentConfigChoice,
  AgentImage,
  InitPayload,
  ProviderSnapshot,
} from "../bridge/types";
import { ComposerInput, extractReferencedFiles } from "../components/ComposerInput";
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
  const [images, setImages] = useState<AgentImage[]>([]);
  const [isolation, setIsolation] = useState<"local" | "worktree">("local");
  const [baseBranch, setBaseBranch] = useState<string>(init.gitInfo?.currentBranch ?? "");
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

  useEffect(() => {
    return onHostMessage((msg) => {
      if (msg.type !== "cycleThoughtLevel" || !selected) return;
      const opt = effectiveConfig.find((o) => o.category === "thought_level" && o.values.length > 1);
      if (!opt) return;
      const idx = opt.values.findIndex((v) => v.value === opt.current);
      const next = opt.values[(idx + 1) % opt.values.length]?.value;
      if (!next) return;
      setChoicesByProvider((prev) => ({
        ...prev,
        [selected.id]: {
          ...(prev[selected.id] ?? {}),
          [opt.id]: next,
        },
      }));
    });
  }, [effectiveConfig, selected]);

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
    if ((!trimmed && images.length === 0) || !selected || submitting) return;
    setSubmitting(true);
    setError(null);
    const configChoices: AgentConfigChoice[] = Object.entries(
      choicesByProvider[selected.id] ?? {},
    ).map(([id, value]) => ({ id, value }));
    const files = extractReferencedFiles(trimmed);
    try {
      await requestHost((id) => ({
        type: "createTask",
        id,
        providerId: selected.id,
        text: trimmed,
        config: configChoices,
        files,
        images,
        isolation,
        baseBranch: isolation === "worktree" ? baseBranch || null : null,
      }));
      setPrompt("");
      setImages([]);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="oa-home">
      <div className="oa-home-inner">
        <div className="oa-home-head">
          <div>
            <h1 className="oa-home-title">新建任务</h1>
            <p className="oa-home-sub">
              项目：<strong>{init.projectName}</strong>
              {init.projectPath ? ` · ${init.projectPath}` : ""}
            </p>
          </div>
          <button
            type="button"
            className="oa-btn"
            onClick={() => sendToHost({ type: "openSettings" })}
          >
            设置…
          </button>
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
            你可以在「设置…」中配置自定义可执行路径或一键打开登录终端。
          </div>
        )}

        {selected?.error && (
          <div className="oa-banner oa-banner-err">{selected.error}</div>
        )}

        <ComposerInput
          value={prompt}
          onChange={setPrompt}
          images={images}
          onImagesChange={setImages}
          commands={selected?.commands ?? []}
          rows={4}
          disabled={submitting}
          placeholder="描述你想让 Agent 完成的任务（输入 @ 引用文件，/ 使用命令，粘贴添加图片）…"
          onSubmit={() => void handleStart()}
          toolbarLeft={
            <>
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
            </>
          }
          toolbarRight={
            <button
              type="button"
              className="oa-btn oa-btn-primary"
              disabled={(!prompt.trim() && images.length === 0) || submitting || !selected?.installed}
              onClick={() => void handleStart()}
            >
              {submitting ? "启动中…" : "开始任务"}
            </button>
          }
        />

        {init.gitInfo?.isGit && (
          <div className="oa-worktree-row">
            <label className="oa-config-toggle">
              <input
                type="radio"
                name="oa-isolation"
                checked={isolation === "local"}
                onChange={() => setIsolation("local")}
              />
              <span>当前工作区{init.gitInfo.currentBranch ? ` (${init.gitInfo.currentBranch})` : ""}</span>
            </label>
            <label className="oa-config-toggle">
              <input
                type="radio"
                name="oa-isolation"
                checked={isolation === "worktree"}
                onChange={() => setIsolation("worktree")}
              />
              <span>新 Git Worktree</span>
            </label>
            {isolation === "worktree" && init.gitInfo.branches.length > 0 && (
              <select
                className="oa-select"
                value={baseBranch}
                onChange={(e) => setBaseBranch(e.target.value)}
                aria-label="基础分支"
              >
                {init.gitInfo.branches.map((b) => (
                  <option key={b} value={b}>
                    基于 {b}
                  </option>
                ))}
              </select>
            )}
          </div>
        )}

        {error && <div className="oa-banner oa-banner-err">{error}</div>}
      </div>
    </div>
  );
}
