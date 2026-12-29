import { Icon } from "./Icons";
import { Markdown, stripInlineMarkdown } from "./Markdown";

export function ThinkingFold({
  text,
  streaming,
  defaultOpen = false,
}: {
  text: string;
  streaming: boolean;
  defaultOpen?: boolean;
}) {
  const firstLine = text.split("\n").find((l) => l.trim()) ?? "";
  const cleaned = stripInlineMarkdown(firstLine);
  const preview = cleaned.length > 88 ? `${cleaned.slice(0, 88)}…` : cleaned;

  return (
    <details className="oa-fold" open={streaming || defaultOpen}>
      <summary className="oa-fold-summary">
        <Icon name="chevron-right" size={12} className="oa-chevron" />
        {streaming ? (
          <span className="oa-shimmer">思考中…</span>
        ) : (
          <span className="oa-fold-preview">{preview || "思考过程"}</span>
        )}
      </summary>
      <div className="oa-fold-body">
        <Markdown text={text} />
      </div>
    </details>
  );
}
