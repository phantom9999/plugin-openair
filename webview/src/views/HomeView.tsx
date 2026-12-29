import { useEffect, useMemo, useRef, useState } from "react";
import { onHostMessage, requestHost, sendToHost } from "../bridge/client";
import type {
  AgentConfigChoice,
  AgentImage,
  InitPayload,
  ProviderSnapshot,
  UiSettings,
} from "../bridge/types";
import { ComposerInput, extractReferencedFiles } from "../components/ComposerInput";
import { ConfigPickers, DropdownSelect } from "../components/ConfigPickers";
import { Icon, VendorIcon } from "../components/Icons";

function ProviderPicker({
  providers,
  selected,
  disabled,
  onSelect,
}: {
  providers: ProviderSnapshot[];
  selected: ProviderSnapshot;
  disabled?: boolean;
  onSelect: (id: string) => void;
}) {
  const wrapRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setOpen(false);
    };
    document.addEventListener("mousedown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  return (
    <div ref={wrapRef} className="oa-picker oa-picker-fixed">
      <button
        type="button"
        className={`oa-picker-trigger oa-vendor-trigger ${open ? "oa-picker-open" : ""}`}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label="选择智能体"
        title={selected.name}
        disabled={disabled}
        onClick={() => setOpen((v) => !v)}
      >
        <VendorIcon providerId={selected.id} size={15} />
        <Icon name="chevron-down" size={11} className="oa-picker-chev" />
      </button>

      {open && (
        <div className="oa-picker-menu oa-picker-menu-wide" role="listbox" aria-label="智能体">
          <div className="oa-picker-menu-head">智能体</div>
          <div className="oa-picker-list">
            {providers.map((p) => {
              const isSelected = p.id === selected.id;
              const meta = [
                p.installed ? p.protocol : "未检测到 CLI",
                p.agentVersion ? `v${p.agentVersion}` : null,
              ]
                .filter(Boolean)
                .join(" · ");
              return (
                <button
                  key={p.id}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  className={`oa-picker-item ${isSelected ? "oa-picker-selected" : ""}`}
                  onClick={() => {
                    setOpen(false);
                    onSelect(p.id);
                  }}
                >
                  <span className="oa-vendor-item-lead">
                    <VendorIcon providerId={p.id} size={15} />
                    <span className="oa-picker-item-main">
                      <span className="oa-picker-item-name">
                        {p.name}
                        <span
                          className={`oa-vendor-status-dot ${p.installed ? "oa-dot-ok" : "oa-dot-err"}`}
                        />
                      </span>
                      {meta && <span className="oa-picker-item-desc">{meta}</span>}
                    </span>
                  </span>
                  <span className="oa-picker-check">
                    {isSelected && <Icon name="check" size={12} />}
                  </span>
                </button>
              );
            })}
          </div>
          <div className="oa-picker-menu-foot">
            <button
              type="button"
              className="oa-picker-foot-btn"
              onClick={() => {
                setOpen(false);
                sendToHost({ type: "openSettings", section: "agents" });
              }}
            >
              <Icon name="settings" size={12} />
              <span>配置 CLI 与环境变量…</span>
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

export function HomeView({
  init,
  providers,
  uiSettings,
}: {
  init: InitPayload;
  providers: ProviderSnapshot[];
  uiSettings: UiSettings;
}) {
  const visibleProviders = useMemo(() => {
    const shown = providers.filter((p) => !p.hidden);
    return shown.length > 0 ? shown : providers;
  }, [providers]);

  const [selectedId, setSelectedId] = useState<string>(() => {
    return visibleProviders.find((p) => p.installed)?.id ?? visibleProviders[0]?.id ?? "claude-acp";
  });
  const [prompt, setPrompt] = useState("");
  const [images, setImages] = useState<AgentImage[]>([]);
  const [isolation, setIsolation] = useState<"local" | "worktree">("local");
  const [baseBranch, setBaseBranch] = useState<string>(init.gitInfo?.currentBranch ?? "");
  const [choicesByProvider, setChoicesByProvider] = useState<Record<string, Record<string, string>>>({});
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const selected = useMemo(
    () => visibleProviders.find((p) => p.id === selectedId) ?? visibleProviders[0],
    [visibleProviders, selectedId],
  );

  useEffect(() => {
    if (selected && selected.id !== selectedId) {
      setSelectedId(selected.id);
    }
  }, [selected, selectedId]);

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

  const branchOptions = useMemo(() => {
    const list = init.gitInfo?.branches ?? [];
    if (list.length > 0) return list.map((b) => ({ value: b, name: b }));
    if (init.gitInfo?.currentBranch) return [{ value: init.gitInfo.currentBranch, name: init.gitInfo.currentBranch }];
    return [];
  }, [init.gitInfo]);

  return (
    <div className="oa-home">
      <div className="oa-home-inner oa-home-centered">
        <h1 className="oa-home-prompt-title">让智能体做点什么？</h1>

        <ComposerInput
          value={prompt}
          onChange={setPrompt}
          images={images}
          onImagesChange={setImages}
          commands={selected?.commands ?? []}
          rows={3}
          disabled={submitting}
          sendWith={uiSettings.sendWith}
          placeholder="描述一个任务。@ 引用文件，/ 运行命令"
          onSubmit={() => void handleStart()}
          toolbarLeft={
            <>
              {selected && (
                <ProviderPicker
                  providers={visibleProviders}
                  selected={selected}
                  disabled={submitting}
                  onSelect={setSelectedId}
                />
              )}
              <ConfigPickers
                options={effectiveConfig}
                disabled={submitting}
                onChange={handleOptionChange}
              />
            </>
          }
          toolbarRight={
            <>
              {selected && (
                <button
                  type="button"
                  className={`oa-composer-icon-btn ${selected.discovering ? "oa-spin-icon" : ""}`}
                  disabled={selected.discovering || !selected.installed}
                  aria-label="刷新模型"
                  title={selected.discovering ? "正在探测模型…" : "刷新模型"}
                  onClick={() =>
                    sendToHost({ type: "discoverModels", providerId: selected.id, force: true })
                  }
                >
                  <Icon name="refresh" size={13} />
                </button>
              )}
              <button
                type="button"
                className="oa-send-btn"
                aria-label="开始任务"
                title={submitting ? "启动中…" : `开始任务 (${uiSettings.sendWith === "mod-enter" ? "⌘/Ctrl+Enter" : "Enter"})`}
                disabled={(!prompt.trim() && images.length === 0) || submitting || !selected?.installed}
                onClick={() => void handleStart()}
              >
                {submitting ? (
                  <span className="oa-spinner oa-spinner-sm" />
                ) : (
                  <Icon name="arrow-up" size={14} />
                )}
              </button>
            </>
          }
        />

        <div className="oa-home-meta-row">
          <span className="oa-home-meta-item" title={init.projectPath}>
            <Icon name="folder" size={13} className="oa-home-meta-icon" />
            <span>{init.projectName}</span>
          </span>

          {init.gitInfo?.isGit && (
            <>
              <DropdownSelect
                label="工作区模式"
                values={[
                  { value: "local", name: "本地", description: "直接在当前工作区编辑" },
                  { value: "worktree", name: "Worktree", description: "在独立 Git Worktree 分支中执行" },
                ]}
                current={isolation}
                compact
                onChange={(val) => setIsolation(val === "worktree" ? "worktree" : "local")}
              />
              {branchOptions.length > 0 && (
                <DropdownSelect
                  label={isolation === "worktree" ? "基础分支" : "当前分支"}
                  values={branchOptions}
                  current={baseBranch || branchOptions[0].value}
                  icon="git-branch"
                  compact
                  disabled={isolation !== "worktree"}
                  onChange={setBaseBranch}
                />
              )}
            </>
          )}
        </div>

        {selected && !selected.installed && (
          <div className="oa-banner oa-banner-warn oa-home-banner">
            <span>
              未在 PATH 中找到 <code>{selected.command.split(" ")[0]}</code>。{selected.loginHint}
            </span>
            <button
              type="button"
              className="oa-action-link"
              onClick={() => sendToHost({ type: "openSettings", section: "agents" })}
            >
              前往设置…
            </button>
          </div>
        )}

        {selected?.error && (
          <div className="oa-banner oa-banner-err oa-home-banner">{selected.error}</div>
        )}

        {error && <div className="oa-banner oa-banner-err oa-home-banner">{error}</div>}
      </div>
    </div>
  );
}
