export function ThinkingFold({
  text,
  streaming,
}: {
  text: string;
  streaming: boolean;
}) {
  const firstLine = text.split("\n").find((l) => l.trim())?.trim() ?? "";
  const preview = firstLine.length > 72 ? `${firstLine.slice(0, 72)}…` : firstLine;

  return (
    <details className="oa-fold" open={streaming}>
      <summary className="oa-fold-summary">
        <span className={streaming ? "oa-thinking-live" : "oa-thinking-done"}>
          {streaming ? "思考中…" : preview || "思考过程"}
        </span>
      </summary>
      <div className="oa-fold-body">{text}</div>
    </details>
  );
}
