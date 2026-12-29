import { useEffect, useRef, useState } from "react";
import type { AgentUsage } from "../bridge/types";

function formatTokens(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}k`;
  return String(n);
}

export function ContextMeter({
  usage,
  showCost = false,
}: {
  usage?: AgentUsage | null;
  showCost?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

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

  if (!usage || usage.size <= 0) return null;

  const pct = Math.min(100, Math.round((usage.used / usage.size) * 100));
  const r = 6;
  const c = 2 * Math.PI * r;
  const offset = c * (1 - pct / 100);
  const color = pct >= 90 ? "var(--oa-red)" : pct >= 75 ? "var(--oa-amber)" : "var(--oa-accent)";

  return (
    <div ref={wrapRef} className="oa-meter-wrap">
      <button
        type="button"
        className="oa-meter-btn"
        title={`上下文窗口：${formatTokens(usage.used)} / ${formatTokens(usage.size)} (${pct}%)`}
        onClick={() => setOpen((v) => !v)}
      >
        <svg width={16} height={16} viewBox="0 0 16 16">
          <circle
            cx={8}
            cy={8}
            r={r}
            fill="none"
            stroke="color-mix(in srgb, var(--oa-fg-muted) 30%, transparent)"
            strokeWidth={1.75}
          />
          <circle
            cx={8}
            cy={8}
            r={r}
            fill="none"
            stroke={color}
            strokeWidth={1.75}
            strokeDasharray={c}
            strokeDashoffset={offset}
            strokeLinecap="round"
            transform="rotate(-90 8 8)"
          />
        </svg>
        <span className="oa-meter-pct">{pct}%</span>
      </button>
      {open && (
        <div className="oa-meter-popover">
          <div className="oa-meter-title">上下文窗口</div>
          <div className="oa-meter-row">
            已用 {formatTokens(usage.used)} / {formatTokens(usage.size)} ({pct}%)
          </div>
          {showCost && usage.cost && (
            <div className="oa-meter-row">
              花费 {usage.cost.amount.toFixed(4)} {usage.cost.currency}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
