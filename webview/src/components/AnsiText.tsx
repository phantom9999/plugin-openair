import type { CSSProperties, ReactNode } from "react";

const ANSI_COLORS: Record<number, string> = {
  30: "#4b5563",
  31: "#e05252",
  32: "#3fb950",
  33: "#d29922",
  34: "#58a6ff",
  35: "#bc8cff",
  36: "#39c5cf",
  37: "#d1d5db",
  90: "#6b7280",
  91: "#ff7b72",
  92: "#56d364",
  93: "#e3b341",
  94: "#79c0ff",
  95: "#d2a8ff",
  96: "#56d4dd",
  97: "#f3f4f6",
};

const ANSI_RE = /\x1b\[([0-9;]*)m/g;

export function AnsiText({ text }: { text: string }) {
  if (!text.includes("\x1b[")) {
    return <>{text}</>;
  }
  const nodes: ReactNode[] = [];
  let lastIndex = 0;
  let style: CSSProperties = {};
  let key = 0;
  ANSI_RE.lastIndex = 0;
  let match: RegExpExecArray | null;

  while ((match = ANSI_RE.exec(text)) !== null) {
    if (match.index > lastIndex) {
      const slice = text.slice(lastIndex, match.index);
      nodes.push(
        Object.keys(style).length > 0 ? (
          <span key={key++} style={style}>
            {slice}
          </span>
        ) : (
          slice
        ),
      );
    }
    const codes = match[1] ? match[1].split(";").map(Number) : [0];
    const next = { ...style };
    for (const c of codes) {
      if (c === 0) {
        for (const k of Object.keys(next)) delete next[k as keyof CSSProperties];
      } else if (c === 1) {
        next.fontWeight = 600;
      } else if (c === 22) {
        delete next.fontWeight;
      } else if (c === 39) {
        delete next.color;
      } else if (ANSI_COLORS[c]) {
        next.color = ANSI_COLORS[c];
      }
    }
    style = next;
    lastIndex = ANSI_RE.lastIndex;
  }

  if (lastIndex < text.length) {
    const tail = text.slice(lastIndex);
    nodes.push(
      Object.keys(style).length > 0 ? (
        <span key={key++} style={style}>
          {tail}
        </span>
      ) : (
        tail
      ),
    );
  }
  return <>{nodes}</>;
}
