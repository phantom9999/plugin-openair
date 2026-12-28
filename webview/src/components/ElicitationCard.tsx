import { useState } from "react";
import { sendToHost } from "../bridge/client";
import type { AgentEntry } from "../bridge/types";

export function ElicitationCard({
  taskId,
  entry,
}: {
  taskId: string;
  entry: AgentEntry;
}) {
  const eid = entry.elicitationId ?? 0;
  const fields = entry.formFields ?? [];
  const urlInfo = entry.urlElicitation;
  const answered = Boolean(entry.chosen);

  const [values, setValues] = useState<Record<string, unknown>>(() => {
    const init: Record<string, unknown> = {};
    for (const f of fields) {
      if (f.kind === "boolean") init[f.name] = f.defaultValues?.[0] === "true";
      else if (f.kind === "choices") init[f.name] = f.defaultValues ?? [];
      else init[f.name] = f.defaultValues?.[0] ?? "";
    }
    return init;
  });

  const submit = (action: "accept" | "decline" | "cancel") => {
    sendToHost({
      type: "answerElicitation",
      taskId,
      elicitationId: eid,
      action,
      values: action === "accept" ? values : undefined,
    });
  };

  return (
    <div className={`oa-permission-card ${answered ? "oa-permission-done" : ""}`}>
      <div className="oa-permission-head">
        <span className="oa-permission-title">
          {answered ? "交互请求已处理" : "需要你的输入"}
        </span>
        {answered && <span className="oa-badge">{entry.chosen}</span>}
      </div>
      <div className="oa-permission-desc">{entry.title}</div>

      {urlInfo && (
        <div className="oa-elicit-url">
          <a href={urlInfo.url} target="_blank" rel="noreferrer" className="oa-md-link">
            {urlInfo.url}
          </a>
        </div>
      )}

      {!answered && fields.length > 0 && (
        <div className="oa-elicit-form">
          {fields.map((f) => (
            <label key={f.name} className="oa-elicit-field">
              <span className="oa-elicit-label">
                {f.title}
                {f.required ? " *" : ""}
              </span>
              {f.description && <span className="oa-hint">{f.description}</span>}
              {f.kind === "boolean" ? (
                <input
                  type="checkbox"
                  checked={Boolean(values[f.name])}
                  onChange={(e) => setValues((v) => ({ ...v, [f.name]: e.target.checked }))}
                />
              ) : f.kind === "choice" ? (
                <select
                  className="oa-select"
                  value={String(values[f.name] ?? "")}
                  onChange={(e) => setValues((v) => ({ ...v, [f.name]: e.target.value }))}
                >
                  <option value="">请选择…</option>
                  {f.options.map((o) => (
                    <option key={o.value} value={o.value}>
                      {o.label}
                    </option>
                  ))}
                </select>
              ) : f.kind === "choices" ? (
                <div className="oa-elicit-checks">
                  {f.options.map((o) => {
                    const list = Array.isArray(values[f.name]) ? (values[f.name] as string[]) : [];
                    const checked = list.includes(o.value);
                    return (
                      <label key={o.value} className="oa-config-toggle">
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={(e) => {
                            const next = e.target.checked
                              ? [...list, o.value]
                              : list.filter((x) => x !== o.value);
                            setValues((v) => ({ ...v, [f.name]: next }));
                          }}
                        />
                        <span>{o.label}</span>
                      </label>
                    );
                  })}
                </div>
              ) : (
                <input
                  className="oa-find-input"
                  type={f.kind === "number" || f.kind === "integer" ? "number" : "text"}
                  value={String(values[f.name] ?? "")}
                  onChange={(e) =>
                    setValues((v) => ({
                      ...v,
                      [f.name]:
                        f.kind === "number" || f.kind === "integer"
                          ? Number(e.target.value)
                          : e.target.value,
                    }))
                  }
                />
              )}
            </label>
          ))}
        </div>
      )}

      {!answered && (
        <div className="oa-permission-actions">
          <button type="button" className="oa-btn oa-btn-primary" onClick={() => submit("accept")}>
            {urlInfo ? "已打开并确认" : "提交"}
          </button>
          <button type="button" className="oa-btn" onClick={() => submit("decline")}>
            拒绝
          </button>
          <button type="button" className="oa-btn oa-btn-ghost" onClick={() => submit("cancel")}>
            取消
          </button>
        </div>
      )}
    </div>
  );
}
