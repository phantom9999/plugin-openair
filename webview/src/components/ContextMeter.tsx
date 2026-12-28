import { useState } from "react";
import type { AgentUsage } from "../bridge/types";

function formatTokens(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}k`;
  return String(n);
}

export function ContextMeter({ usage }: { usage?: AgentUsage | null }) {
  const [open, setOpen] = useState(false);
  if (!usage || usage.size <= 0) return null;

  const pct = Math.min(100, Math.round((usage.used / usage.size) * 100));
  const r = 7;
  const c = 2 * Math.PI * r;
  const offset = c * (1 - pct / 100);
  const color = pct >= 90 ? "#e05252" : pct >= 75 ? "#d29922" : "var(--oa-accent)";

  return (
    <div className="oa-meter-wrap">
      <button
        type="button"
        className="oa-meter-btn"
        title={`上下文窗口：${formatTokens(usage.used)} / ${formatTokens(usage.size)} (${pct}%)`}
        onClick={() => setOpen((v) => !v)}
      >
        <svg width={18} height={18} viewBox="0 0 18 18">
          <circle
            cx={9}
            cy={9}
            r={r}
            fill="none"
            stroke="var(--oa-border)"
            strokeWidth={2}
          />
          <circle
            cx={9}
            cy={9}
            r={r}
            fill="none"
            stroke={color}
            strokeWidth={2}
            strokeDasharray={c}
            strokeDashoffset={offset}
            strokeLinecap="round"
            transform="rotate(-90 9 9)"
          />
        </svg>
        <span className="oa-meter-pct">{pct}%</span>
      </button>
      {open && (
        <div className="oa-meter-popover">
          <div>
            <strong>上下文窗口</strong>
          </div>
          <div>
            已用：{formatTokens(usage.used)} / {formatTokens(usage.size)} tokens ({pct}%)
          </div>
          {usage.cost && (
            <div>
              花费：{usage.cost.amount.toFixed(4)} {usage.cost.currency}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
