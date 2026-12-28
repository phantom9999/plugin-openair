import type { AgentConfigOption } from "../bridge/types";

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

  return (
    <div className="oa-config-pickers">
      {options.map((opt) => {
        if (opt.isBoolean) {
          const checked = opt.current === "true";
          return (
            <label key={opt.id} className="oa-config-toggle" title={opt.description ?? opt.name}>
              <input
                type="checkbox"
                checked={checked}
                disabled={disabled}
                onChange={(e) => onChange(opt.id, e.target.checked ? "true" : "false")}
              />
              <span>{opt.name}</span>
            </label>
          );
        }
        return (
          <select
            key={opt.id}
            className="oa-select"
            aria-label={opt.name}
            title={opt.description ?? opt.name}
            disabled={disabled}
            value={opt.current ?? opt.values[0]?.value ?? ""}
            onChange={(e) => onChange(opt.id, e.target.value)}
          >
            {opt.values.map((v) => (
              <option key={v.value} value={v.value}>
                {v.name}
              </option>
            ))}
          </select>
        );
      })}
    </div>
  );
}
