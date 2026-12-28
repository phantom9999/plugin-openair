import type { AgentEntry } from "../bridge/types";

export function PlanCard({ entry }: { entry: AgentEntry }) {
  const items = entry.items ?? [];
  if (items.length === 0) return null;

  return (
    <div className="oa-plan-card">
      <div className="oa-plan-title">
        执行计划{entry.explanation ? ` · ${entry.explanation}` : ""}
      </div>
      <ul className="oa-plan-list">
        {items.map((item, idx) => {
          const mark =
            item.status === "completed"
              ? "✓"
              : item.status === "in_progress"
                ? "●"
                : "○";
          return (
            <li key={idx} className={`oa-plan-item oa-plan-${item.status}`}>
              <span className="oa-plan-mark">{mark}</span>
              <span>{item.content}</span>
            </li>
          );
        })}
      </ul>
    </div>
  );
}
