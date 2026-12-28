import { useEffect, useMemo, useRef, useState } from "react";
import type { AgentConfigOption, AgentConfigValue } from "../bridge/types";
import { Icon, type IconName } from "./Icons";

function useOutsideClose(
  ref: { current: HTMLElement | null },
  open: boolean,
  onClose: () => void,
) {
  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) {
        onClose();
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("mousedown", onPointerDown);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onPointerDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [ref, open, onClose]);
}

function optionIcon(opt: AgentConfigOption): IconName | null {
  const cat = opt.category?.toLowerCase() ?? "";
  const id = opt.id.toLowerCase();
  if (cat === "mode" || id === "mode" || id.includes("permission")) return "lock";
  if (cat === "thought_level" || id.includes("thought") || id.includes("effort")) return null;
  if (cat === "model" || id === "model") return null;
  return null;
}

export function DropdownSelect({
  label,
  title,
  values,
  current,
  disabled,
  icon,
  compact = false,
  className,
  align = "left",
  onChange,
}: {
  label: string;
  title?: string;
  values: AgentConfigValue[];
  current?: string | null;
  disabled?: boolean;
  icon?: IconName | null;
  compact?: boolean;
  className?: string;
  align?: "left" | "right";
  onChange: (value: string) => void;
}) {
  const wrapRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [activeIdx, setActiveIdx] = useState(0);

  useOutsideClose(wrapRef, open, () => {
    setOpen(false);
    setQuery("");
  });

  const selected = useMemo(
    () => values.find((v) => v.value === current) ?? values[0],
    [values, current],
  );

  const showSearch = values.length > 7;
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return values;
    return values.filter(
      (v) =>
        v.name.toLowerCase().includes(q) ||
        v.value.toLowerCase().includes(q) ||
        (v.description?.toLowerCase().includes(q) ?? false),
    );
  }, [values, query]);

  useEffect(() => {
    if (!open) return;
    const idx = Math.max(
      0,
      filtered.findIndex((v) => v.value === selected?.value),
    );
    setActiveIdx(idx);
    if (showSearch) {
      window.requestAnimationFrame(() => searchRef.current?.focus());
    }
  }, [open, showSearch, selected?.value]);

  useEffect(() => {
    if (!open) return;
    const el = listRef.current?.querySelector(`[data-opt-idx="${activeIdx}"]`) as HTMLElement | null;
    el?.scrollIntoView({ block: "nearest" });
  }, [open, activeIdx]);

  const choose = (val: string) => {
    setOpen(false);
    setQuery("");
    if (val !== current) onChange(val);
  };

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (!open) {
      if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        e.preventDefault();
        setOpen(true);
      }
      return;
    }
    if (e.key === "ArrowDown") {
      e.preventDefault();
      setActiveIdx((i) => (filtered.length > 0 ? (i + 1) % filtered.length : 0));
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      setActiveIdx((i) => (filtered.length > 0 ? (i - 1 + filtered.length) % filtered.length : 0));
    } else if (e.key === "Enter") {
      e.preventDefault();
      const target = filtered[activeIdx];
      if (target) choose(target.value);
    } else if (e.key === "Escape") {
      e.preventDefault();
      setOpen(false);
      setQuery("");
    }
  };

  const display = selected?.name ?? label;

  return (
    <div ref={wrapRef} className={`oa-picker ${className ?? ""}`}>
      <button
        type="button"
        className={`oa-picker-trigger ${open ? "oa-picker-open" : ""} ${compact ? "oa-picker-compact" : ""}`}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label={label}
        title={title ?? `${label}: ${display}`}
        disabled={disabled}
        onClick={() => setOpen((v) => !v)}
        onKeyDown={handleKeyDown}
      >
        {icon && <Icon name={icon} size={13} className="oa-picker-icon" />}
        <span className="oa-picker-label">{display}</span>
        <Icon name="chevron-down" size={11} className="oa-picker-chev" />
      </button>

      {open && (
        <div
          className={`oa-picker-menu ${align === "right" ? "oa-picker-menu-right" : ""}`}
          role="listbox"
          aria-label={label}
          onKeyDown={handleKeyDown}
        >
          <div className="oa-picker-menu-head">{label}</div>
          {showSearch && (
            <div className="oa-picker-search-wrap">
              <Icon name="search" size={12} className="oa-picker-search-icon" />
              <input
                ref={searchRef}
                type="text"
                className="oa-picker-search"
                placeholder="筛选…"
                value={query}
                onChange={(e) => {
                  setQuery(e.target.value);
                  setActiveIdx(0);
                }}
              />
            </div>
          )}
          <div ref={listRef} className="oa-picker-list">
            {filtered.length === 0 ? (
              <div className="oa-picker-empty">无匹配项</div>
            ) : (
              filtered.map((v, idx) => {
                const isSelected = v.value === selected?.value;
                const isActive = idx === activeIdx;
                return (
                  <button
                    key={v.value}
                    data-opt-idx={idx}
                    type="button"
                    role="option"
                    aria-selected={isSelected}
                    className={`oa-picker-item ${isSelected ? "oa-picker-selected" : ""} ${isActive ? "oa-picker-active" : ""}`}
                    onMouseEnter={() => setActiveIdx(idx)}
                    onClick={() => choose(v.value)}
                  >
                    <span className="oa-picker-item-main">
                      <span className="oa-picker-item-name">{v.name}</span>
                      {v.description && (
                        <span className="oa-picker-item-desc">{v.description}</span>
                      )}
                    </span>
                    <span className="oa-picker-check">
                      {isSelected && <Icon name="check" size={12} />}
                    </span>
                  </button>
                );
              })
            )}
          </div>
        </div>
      )}
    </div>
  );
}

/**
 * Overflow popover for boolean toggles and secondary options so the composer
 * toolbar always stays crisp and single-line like OpenIDEA.
 */
function ExtraOptionsMenu({
  options,
  disabled,
  onChange,
}: {
  options: AgentConfigOption[];
  disabled?: boolean;
  onChange: (optionId: string, value: string) => void;
}) {
  const wrapRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);

  useOutsideClose(wrapRef, open, () => setOpen(false));

  const activeCount = options.filter((o) => o.isBoolean && o.current === "true").length;

  return (
    <div ref={wrapRef} className="oa-picker oa-picker-fixed">
      <button
        type="button"
        className={`oa-picker-trigger oa-picker-icon-btn ${open ? "oa-picker-open" : ""} ${activeCount > 0 ? "oa-picker-tinted" : ""}`}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label="更多模型参数"
        title="更多参数"
        disabled={disabled}
        onClick={() => setOpen((v) => !v)}
      >
        <Icon name="sliders" size={13} />
        {activeCount > 0 && <span className="oa-picker-dot" />}
      </button>

      {open && (
        <div className="oa-picker-menu oa-picker-menu-wide" role="menu">
          <div className="oa-picker-menu-head">参数</div>
          <div className="oa-extra-list">
            {options.map((opt) => {
              if (opt.isBoolean) {
                const checked = opt.current === "true";
                return (
                  <button
                    key={opt.id}
                    type="button"
                    role="menuitemcheckbox"
                    aria-checked={checked}
                    className="oa-extra-row"
                    disabled={disabled}
                    onClick={() => onChange(opt.id, checked ? "false" : "true")}
                  >
                    <span className="oa-picker-item-main">
                      <span className="oa-picker-item-name">{opt.name}</span>
                      {opt.description && (
                        <span className="oa-picker-item-desc">{opt.description}</span>
                      )}
                    </span>
                    <span className={`oa-switch ${checked ? "oa-switch-on" : ""}`}>
                      <span className="oa-switch-thumb" />
                    </span>
                  </button>
                );
              }
              return (
                <div key={opt.id} className="oa-extra-select-group">
                  <div className="oa-extra-select-label">{opt.name}</div>
                  <div className="oa-extra-chips">
                    {opt.values.map((v) => {
                      const active = v.value === (opt.current ?? opt.values[0]?.value);
                      return (
                        <button
                          key={v.value}
                          type="button"
                          className={`oa-extra-chip ${active ? "oa-extra-chip-active" : ""}`}
                          disabled={disabled}
                          onClick={() => onChange(opt.id, v.value)}
                        >
                          {v.name}
                        </button>
                      );
                    })}
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}

function isModelOption(opt: AgentConfigOption): boolean {
  return !opt.isBoolean && (opt.category === "model" || opt.id.toLowerCase() === "model");
}

function isThoughtOption(opt: AgentConfigOption): boolean {
  const cat = opt.category?.toLowerCase() ?? "";
  const id = opt.id.toLowerCase();
  return !opt.isBoolean && (cat === "thought_level" || id.includes("thought") || id.includes("effort"));
}

function isModeOption(opt: AgentConfigOption): boolean {
  const cat = opt.category?.toLowerCase() ?? "";
  const id = opt.id.toLowerCase();
  return !opt.isBoolean && (cat === "mode" || id === "mode" || id.includes("permission"));
}

export function ConfigPickers({
  options,
  disabled,
  onChange,
}: {
  options: AgentConfigOption[];
  disabled?: boolean;
  onChange: (optionId: string, value: string) => void;
}) {
  if (options.length === 0) return null;

  // Keep the main toolbar strictly single-line like OpenIDEA:
  // model · thought_level   [lock] mode   [sliders] extras
  const modelOpt = options.find(isModelOption);
  const thoughtOpt = options.find(isThoughtOption);
  const modeOpt = options.find(isModeOption);
  const extras = options.filter(
    (o) => o !== modelOpt && o !== thoughtOpt && o !== modeOpt,
  );

  const inlineBooleans: AgentConfigOption[] = [];
  const overflowExtras: AgentConfigOption[] = [];
  for (const ex of extras) {
    if (ex.isBoolean && extras.length === 1 && !modeOpt) {
      inlineBooleans.push(ex);
    } else {
      overflowExtras.push(ex);
    }
  }

  return (
    <div className="oa-config-pickers">
      {modelOpt && (
        <DropdownSelect
          label={modelOpt.name}
          title={modelOpt.description ?? modelOpt.name}
          values={modelOpt.values}
          current={modelOpt.current}
          disabled={disabled}
          className="oa-picker-shrink"
          onChange={(val) => onChange(modelOpt.id, val)}
        />
      )}

      {modelOpt && thoughtOpt && <span className="oa-picker-sep">·</span>}

      {thoughtOpt && (
        <DropdownSelect
          label={thoughtOpt.name}
          title={thoughtOpt.description ?? thoughtOpt.name}
          values={thoughtOpt.values}
          current={thoughtOpt.current}
          disabled={disabled}
          compact
          className="oa-picker-fixed"
          onChange={(val) => onChange(thoughtOpt.id, val)}
        />
      )}

      {modeOpt && (
        <DropdownSelect
          label={modeOpt.name}
          title={modeOpt.description ?? modeOpt.name}
          values={modeOpt.values}
          current={modeOpt.current}
          disabled={disabled}
          icon={optionIcon(modeOpt)}
          className="oa-picker-fixed"
          onChange={(val) => onChange(modeOpt.id, val)}
        />
      )}

      {inlineBooleans.map((opt) => {
        const checked = opt.current === "true";
        return (
          <button
            key={opt.id}
            type="button"
            className={`oa-toggle-pill ${checked ? "oa-toggle-pill-on" : ""}`}
            aria-pressed={checked}
            title={opt.description ?? opt.name}
            disabled={disabled}
            onClick={() => onChange(opt.id, checked ? "false" : "true")}
          >
            <Icon name="sparkles" size={11} />
            <span>{opt.name}</span>
          </button>
        );
      })}

      {overflowExtras.length > 0 && (
        <ExtraOptionsMenu
          options={overflowExtras}
          disabled={disabled}
          onChange={onChange}
        />
      )}
    </div>
  );
}
