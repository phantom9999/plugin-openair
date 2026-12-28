import type { AgentEntry } from "../bridge/types";
import { Icon } from "./Icons";

export function PlanCard({ entry }: { entry: AgentEntry }) {
  const items = entry.items ?? [];
  if (items.length === 0) return null;

  const doneCount = items.filter((i) => i.status === "completed").length;

  return (
    <div className="oa-plan-block">
      <div className="oa-plan-head">
        <Icon name="plan" size={13} className="oa-tool-icon" />
        <span className="oa-plan-title">
          执行计划{entry.explanation ? ` · ${entry.explanation}` : ""}
        </span>
        <span className="oa-tool-meta">
          {doneCount}/{items.length}
        </span>
      </div>
      <ul className="oa-plan-list">
        {items.map((item, idx) => (
          <li key={idx} className={`oa-plan-item oa-plan-${item.status}`}>
            <span className="oa-plan-mark">
              {item.status === "completed" ? (
                <Icon name="check-circle" size={13} />
              ) : item.status === "in_progress" ? (
                <Icon name="dot" size={13} />
              ) : (
                <Icon name="circle" size={12} />
              )}
            </span>
            <span>{item.content}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
