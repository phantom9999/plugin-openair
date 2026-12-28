import { useState, type ReactNode } from "react";
import { sendToHost } from "../bridge/client";

const FILE_REF_RE = /^([./~a-zA-Z0-9_-]+(?:\/[a-zA-Z0-9._-]+)+\.(?:c|cc|cpp|cxx|h|hh|hpp|hxx|cmake|txt|md|json|yaml|yml|toml|py|js|ts|tsx|kt|java|rs|go|sh))(?::(\d+))?$/;

function openFile(path: string, line?: number) {
  sendToHost({ type: "openFile", path, line: line ?? null });
}

function CodeBlock({ lang, code }: { lang: string; code: string }) {
  const [copied, setCopied] = useState(false);

  const handleCopy = () => {
    void navigator.clipboard?.writeText(code).then(() => {
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1400);
    });
  };

  return (
    <div className="oa-code-block">
      <div className="oa-code-header">
        <span>{lang || "text"}</span>
        <button type="button" className="oa-code-copy" onClick={handleCopy}>
          {copied ? "已复制" : "复制"}
        </button>
      </div>
      <pre>
        <code>{code}</code>
      </pre>
    </div>
  );
}

function renderInline(text: string, keyPrefix: string): ReactNode[] {
  const out: ReactNode[] = [];
  const re = /(`[^`\n]+`|\*\*[^*\n]+\*\*|\*[^*\n]+\*|~~[^~\n]+~~|\[[^\]]+\]\([^)\s]+\))/g;
  let last = 0;
  let idx = 0;
  let m: RegExpExecArray | null;

  while ((m = re.exec(text)) !== null) {
    if (m.index > last) {
      out.push(text.slice(last, m.index));
    }
    const token = m[0];
    const k = `${keyPrefix}-${idx++}`;
    if (token.startsWith("`")) {
      const inner = token.slice(1, -1);
      const fileMatch = FILE_REF_RE.exec(inner);
      if (fileMatch) {
        const line = fileMatch[2] ? Number(fileMatch[2]) : undefined;
        out.push(
          <button
            key={k}
            type="button"
            className="oa-file-link"
            onClick={() => openFile(fileMatch[1], line)}
            title={`在 CLion 中打开 ${inner}`}
          >
            {inner}
          </button>,
        );
      } else {
        out.push(
          <code key={k} className="oa-inline-code">
            {inner}
          </code>,
        );
      }
    } else if (token.startsWith("**")) {
      out.push(<strong key={k}>{token.slice(2, -2)}</strong>);
    } else if (token.startsWith("~~")) {
      out.push(<del key={k}>{token.slice(2, -2)}</del>);
    } else if (token.startsWith("*")) {
      out.push(<em key={k}>{token.slice(1, -1)}</em>);
    } else if (token.startsWith("[")) {
      const linkMatch = /^\[([^\]]+)\]\(([^)\s]+)\)$/.exec(token);
      if (linkMatch) {
        const href = linkMatch[2];
        const isSafeUrl = href.startsWith("https://") || href.startsWith("http://");
        if (isSafeUrl) {
          out.push(
            <a key={k} href={href} target="_blank" rel="noreferrer" className="oa-md-link">
              {linkMatch[1]}
            </a>,
          );
        } else {
          out.push(linkMatch[1]);
        }
      } else {
        out.push(token);
      }
    }
    last = re.lastIndex;
  }

  if (last < text.length) {
    out.push(text.slice(last));
  }
  return out;
}

export function Markdown({ text }: { text: string }) {
  const blocks: ReactNode[] = [];
  const lines = text.split("\n");
  let i = 0;
  let blockKey = 0;

  while (i < lines.length) {
    const line = lines[i];

    // Fenced code block
    const fence = /^```([^\s`]*)\s*$/.exec(line);
    if (fence) {
      const lang = fence[1];
      const codeLines: string[] = [];
      i++;
      while (i < lines.length && !lines[i].startsWith("```")) {
        codeLines.push(lines[i]);
        i++;
      }
      if (i < lines.length) i++;
      blocks.push(<CodeBlock key={blockKey++} lang={lang} code={codeLines.join("\n")} />);
      continue;
    }

    // Blank line
    if (!line.trim()) {
      i++;
      continue;
    }

    // Heading
    const heading = /^(#{1,6})\s+(.*)$/.exec(line);
    if (heading) {
      const level = heading[1].length;
      const content = renderInline(heading[2], `h-${blockKey}`);
      const k = blockKey++;
      if (level <= 2) blocks.push(<h3 key={k} className="oa-md-h">{content}</h3>);
      else blocks.push(<h4 key={k} className="oa-md-h">{content}</h4>);
      i++;
      continue;
    }

    // Blockquote
    if (line.startsWith(">")) {
      const quoteLines: string[] = [];
      while (i < lines.length && lines[i].startsWith(">")) {
        quoteLines.push(lines[i].replace(/^>\s?/, ""));
        i++;
      }
      blocks.push(
        <blockquote key={blockKey++} className="oa-md-quote">
          {renderInline(quoteLines.join("\n"), `q-${blockKey}`)}
        </blockquote>,
      );
      continue;
    }

    // Unordered list
    if (/^\s*[-*]\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^\s*[-*]\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^\s*[-*]\s+/, ""));
        i++;
      }
      blocks.push(
        <ul key={blockKey++} className="oa-md-list">
          {items.map((item, idx) => (
            <li key={idx}>{renderInline(item, `ul-${blockKey}-${idx}`)}</li>
          ))}
        </ul>,
      );
      continue;
    }

    // Ordered list
    if (/^\s*\d+\.\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^\s*\d+\.\s+/, ""));
        i++;
      }
      blocks.push(
        <ol key={blockKey++} className="oa-md-list">
          {items.map((item, idx) => (
            <li key={idx}>{renderInline(item, `ol-${blockKey}-${idx}`)}</li>
          ))}
        </ol>,
      );
      continue;
    }

    // Paragraph
    const paraLines: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() &&
      !lines[i].startsWith("```") &&
      !/^(#{1,6})\s+/.test(lines[i]) &&
      !lines[i].startsWith(">") &&
      !/^\s*[-*]\s+/.test(lines[i]) &&
      !/^\s*\d+\.\s+/.test(lines[i])
    ) {
      paraLines.push(lines[i]);
      i++;
    }
    blocks.push(
      <p key={blockKey++} className="oa-md-p">
        {renderInline(paraLines.join("\n"), `p-${blockKey}`)}
      </p>,
    );
  }

  return <div className="oa-markdown">{blocks}</div>;
}
