import { useMemo, useState, type ReactNode } from "react";
import { sendToHost } from "../bridge/client";
import { Icon } from "./Icons";

const FILE_REF_RE =
  /^([./~a-zA-Z0-9_-]+(?:\/[a-zA-Z0-9._-]+)+\.(?:c|cc|cpp|cxx|h|hh|hpp|hxx|cmake|txt|md|json|yaml|yml|toml|py|js|ts|tsx|kt|java|rs|go|sh))(?::(\d+))?$/;

const C_FAMILY = new Set([
  "c", "h", "cc", "cpp", "cxx", "hpp", "hxx", "hh",
  "rs", "rust", "kt", "kotlin", "java", "go", "js", "jsx", "ts", "tsx",
  "mjs", "cjs", "cs", "swift",
]);
const HASH_CMT_LANGS = new Set([
  "py", "python", "sh", "bash", "zsh", "shell", "yaml", "yml", "toml", "cmake", "ini", "conf",
]);
const KEYWORD_SETS: Record<string, Set<string>> = {
  common: new Set([
    "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
    "return", "try", "catch", "finally", "throw", "throws", "new", "delete", "this", "self",
    "super", "true", "false", "null", "nullptr", "None", "True", "False", "undefined",
    "class", "struct", "enum", "union", "interface", "trait", "impl", "type", "typedef",
    "using", "namespace", "package", "import", "export", "from", "as", "module",
    "public", "private", "protected", "static", "const", "constexpr", "consteval", "final",
    "virtual", "override", "inline", "extern", "mut", "let", "var", "val", "fun", "fn",
    "def", "function", "async", "await", "yield", "match", "when", "in", "is", "not",
    "and", "or", "pub", "use", "mod", "ref", "where", "auto", "void", "bool", "int",
    "long", "short", "char", "float", "double", "unsigned", "signed", "size_t", "uint32_t",
    "uint64_t", "int32_t", "int64_t", "string", "str", "number", "boolean", "any",
    "template", "typename", "noexcept", "explicit", "operator", "sizeof", "alignof",
    "decltype", "concept", "requires", "co_await", "co_return", "co_yield", "lambda",
    "elif", "pass", "with", "raise", "global", "nonlocal", "del", "assert",
    "select", "where", "insert", "update", "create", "table", "into", "values",
    "set", "join", "on", "order", "by", "group", "limit", "then", "fi", "done", "esac",
  ]),
};

function openFile(path: string, line?: number) {
  sendToHost({ type: "openFile", path, line: line ?? null });
}

function normalizeLang(lang: string): string {
  return lang.trim().toLowerCase().split(/\s+/)[0] ?? "";
}

function highlightCode(code: string, rawLang: string): ReactNode {
  const lang = normalizeLang(rawLang);
  if (!lang || lang === "text" || lang === "txt" || lang === "plain" || lang === "output") {
    return code;
  }
  const isJson = lang === "json" || lang === "jsonc";
  const isHashCmt = HASH_CMT_LANGS.has(lang);
  const isSlashCmt = C_FAMILY.has(lang) || lang === "jsonc" || lang === "css" || lang === "scss";
  const isSql = lang === "sql";

  const nodes: ReactNode[] = [];
  const len = code.length;
  let i = 0;
  let plainStart = 0;
  let key = 0;

  const flushPlain = (end: number) => {
    if (end > plainStart) {
      nodes.push(code.slice(plainStart, end));
    }
  };

  while (i < len) {
    const ch = code[i];
    const next = i + 1 < len ? code[i + 1] : "";

    // Line comments
    if ((isSlashCmt && ch === "/" && next === "/") || (isSql && ch === "-" && next === "-")) {
      flushPlain(i);
      const end = code.indexOf("\n", i);
      const stop = end === -1 ? len : end;
      nodes.push(
        <span key={key++} className="oa-syn-cmt">
          {code.slice(i, stop)}
        </span>,
      );
      i = stop;
      plainStart = i;
      continue;
    }

    // Block comments /* ... */
    if (isSlashCmt && ch === "/" && next === "*") {
      flushPlain(i);
      const end = code.indexOf("*/", i + 2);
      const stop = end === -1 ? len : end + 2;
      nodes.push(
        <span key={key++} className="oa-syn-cmt">
          {code.slice(i, stop)}
        </span>,
      );
      i = stop;
      plainStart = i;
      continue;
    }

    // Hash comments or C preprocessor directives
    if (ch === "#") {
      if (isHashCmt && (i === 0 || code[i - 1] === "\n" || code[i - 1] === " " || code[i - 1] === "\t")) {
        flushPlain(i);
        const end = code.indexOf("\n", i);
        const stop = end === -1 ? len : end;
        nodes.push(
          <span key={key++} className="oa-syn-cmt">
            {code.slice(i, stop)}
          </span>,
        );
        i = stop;
        plainStart = i;
        continue;
      }
      if (C_FAMILY.has(lang) && (i === 0 || code[i - 1] === "\n")) {
        flushPlain(i);
        let j = i + 1;
        while (j < len && /[a-zA-Z_]/.test(code[j])) j++;
        nodes.push(
          <span key={key++} className="oa-syn-kw">
            {code.slice(i, j)}
          </span>,
        );
        i = j;
        plainStart = i;
        continue;
      }
    }

    // Strings ("...", '...', `...`)
    if (ch === '"' || ch === "'" || (ch === "`" && !isHashCmt)) {
      flushPlain(i);
      const quote = ch;
      let j = i + 1;
      while (j < len) {
        if (code[j] === "\\") {
          j += 2;
          continue;
        }
        if (code[j] === quote) {
          j++;
          break;
        }
        if (code[j] === "\n" && quote !== "`") break;
        j++;
      }
      const token = code.slice(i, j);
      // JSON keys vs string values
      let isKey = false;
      if (isJson && quote === '"') {
        let k = j;
        while (k < len && (code[k] === " " || code[k] === "\t")) k++;
        if (code[k] === ":") isKey = true;
      }
      nodes.push(
        <span key={key++} className={isKey ? "oa-syn-fn" : "oa-syn-str"}>
          {token}
        </span>,
      );
      i = j;
      plainStart = i;
      continue;
    }

    // Numbers
    if (/[0-9]/.test(ch) && (i === 0 || !/[a-zA-Z0-9_]/.test(code[i - 1]))) {
      flushPlain(i);
      let j = i + 1;
      while (j < len && /[0-9a-fA-FxXbBoO._uUlLfF]/.test(code[j])) j++;
      nodes.push(
        <span key={key++} className="oa-syn-num">
          {code.slice(i, j)}
        </span>,
      );
      i = j;
      plainStart = i;
      continue;
    }

    // Identifiers & keywords
    if (/[a-zA-Z_]/.test(ch)) {
      let j = i + 1;
      while (j < len && /[a-zA-Z0-9_]/.test(code[j])) j++;
      const word = code.slice(i, j);
      const lower = word.toLowerCase();
      if (KEYWORD_SETS.common.has(word) || (isSql && KEYWORD_SETS.common.has(lower))) {
        flushPlain(i);
        nodes.push(
          <span key={key++} className="oa-syn-kw">
            {word}
          </span>,
        );
        plainStart = j;
      } else if (code[j] === "(" && !isJson) {
        flushPlain(i);
        nodes.push(
          <span key={key++} className="oa-syn-fn">
            {word}
          </span>,
        );
        plainStart = j;
      } else if (/^[A-Z][a-zA-Z0-9_]*$/.test(word) && word.length > 1 && !isJson && !isHashCmt) {
        flushPlain(i);
        nodes.push(
          <span key={key++} className="oa-syn-type">
            {word}
          </span>,
        );
        plainStart = j;
      }
      i = j;
      continue;
    }

    i++;
  }
  flushPlain(len);
  return nodes;
}

function CodeBlock({ lang, code }: { lang: string; code: string }) {
  const [copied, setCopied] = useState(false);
  const highlighted = useMemo(() => highlightCode(code, lang), [code, lang]);

  const handleCopy = () => {
    void navigator.clipboard?.writeText(code).then(() => {
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1400);
    });
  };

  return (
    <div className="oa-code-block">
      <div className="oa-code-header">
        <span className="oa-code-lang">{lang || "text"}</span>
        <button type="button" className="oa-code-copy" onClick={handleCopy}>
          <Icon name={copied ? "check" : "copy"} size={12} />
          <span>{copied ? "已复制" : "复制"}</span>
        </button>
      </div>
      <pre>
        <code>{highlighted}</code>
      </pre>
    </div>
  );
}

/** Strips basic inline Markdown tokens for clean collapsed previews. */
export function stripInlineMarkdown(text: string): string {
  return text
    .replace(/^\s*(?:#{1,6}\s+|[-*+]\s+|\d+\.\s+|>\s*)/, "")
    .replace(/`([^`]+)`/g, "$1")
    .replace(/\*\*([^*]+)\*\*/g, "$1")
    .replace(/\*([^*]+)\*/g, "$1")
    .replace(/__([^_]+)__/g, "$1")
    .replace(/_([^_]+)_/g, "$1")
    .replace(/~~([^~]+)~~/g, "$1")
    .replace(/\[([^\]]+)\]\([^)\s]+\)/g, "$1")
    .trim();
}

function renderInline(text: string, keyPrefix: string): ReactNode[] {
  const out: ReactNode[] = [];
  const re =
    /(`[^`\n]+`|\*\*[^*\n]+\*\*|__[^_\n]+__|\*[^*\n]+\*|~~[^~\n]+~~|\[[^\]]+\]\([^)\s]+\))/g;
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
    } else if (token.startsWith("**") || token.startsWith("__")) {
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

function splitTableRow(line: string): string[] {
  const trimmed = line.trim().replace(/^\|/, "").replace(/\|$/, "");
  const cells: string[] = [];
  let cur = "";
  let inCode = false;
  for (let i = 0; i < trimmed.length; i++) {
    const ch = trimmed[i];
    if (ch === "\\" && i + 1 < trimmed.length && trimmed[i + 1] === "|") {
      cur += "|";
      i++;
      continue;
    }
    if (ch === "`") inCode = !inCode;
    if (ch === "|" && !inCode) {
      cells.push(cur.trim());
      cur = "";
    } else {
      cur += ch;
    }
  }
  cells.push(cur.trim());
  return cells;
}

function parseTableAlign(line: string): Array<"left" | "center" | "right" | undefined> | null {
  const trimmed = line.trim();
  if (!trimmed.includes("|") && !trimmed.includes("-")) return null;
  const cells = splitTableRow(trimmed);
  if (cells.length === 0) return null;
  const aligns: Array<"left" | "center" | "right" | undefined> = [];
  for (const c of cells) {
    if (!/^:?-{2,}:?$/.test(c)) return null;
    if (c.startsWith(":") && c.endsWith(":")) aligns.push("center");
    else if (c.endsWith(":")) aligns.push("right");
    else if (c.startsWith(":")) aligns.push("left");
    else aligns.push(undefined);
  }
  return aligns;
}

interface ListEntry {
  indent: number;
  text: string;
  checked?: boolean;
}

function isListLine(line: string): boolean {
  return /^\s*(?:[-*+]|\d+\.)\s+/.test(line);
}

export function Markdown({ text }: { text: string }) {
  const blocks = useMemo(() => {
    const out: ReactNode[] = [];
    const lines = text.split("\n");
    let i = 0;
    let blockKey = 0;

    while (i < lines.length) {
      const line = lines[i];

      // Fenced code block
      const fence = /^\s*(`{3,})([^\s`]*)\s*$/.exec(line);
      if (fence) {
        const marker = fence[1];
        const lang = fence[2];
        const codeLines: string[] = [];
        i++;
        while (i < lines.length && !new RegExp(`^\\s*${marker}\\s*$`).test(lines[i])) {
          codeLines.push(lines[i]);
          i++;
        }
        if (i < lines.length) i++;
        out.push(<CodeBlock key={blockKey++} lang={lang} code={codeLines.join("\n")} />);
        continue;
      }

      // Blank line
      if (!line.trim()) {
        i++;
        continue;
      }

      // Horizontal rule
      if (/^\s*(?:---+|[*]{3,}|___+)\s*$/.test(line)) {
        out.push(<hr key={blockKey++} className="oa-md-hr" />);
        i++;
        continue;
      }

      // Heading
      const heading = /^(#{1,6})\s+(.*)$/.exec(line);
      if (heading) {
        const level = heading[1].length;
        const content = renderInline(heading[2], `h-${blockKey}`);
        const k = blockKey++;
        out.push(
          <h3 key={k} className={`oa-md-h oa-md-h${Math.min(level, 4)}`}>
            {content}
          </h3>,
        );
        i++;
        continue;
      }

      // GFM Table
      if (line.includes("|") && i + 1 < lines.length) {
        const aligns = parseTableAlign(lines[i + 1]);
        if (aligns) {
          const headers = splitTableRow(line);
          i += 2;
          const rows: string[][] = [];
          while (i < lines.length && lines[i].trim() && lines[i].includes("|")) {
            rows.push(splitTableRow(lines[i]));
            i++;
          }
          const tk = blockKey++;
          out.push(
            <div key={tk} className="oa-md-table-wrap">
              <table className="oa-md-table">
                <thead>
                  <tr>
                    {headers.map((h, ci) => (
                      <th key={ci} style={aligns[ci] ? { textAlign: aligns[ci] } : undefined}>
                        {renderInline(h, `th-${tk}-${ci}`)}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {rows.map((row, ri) => (
                    <tr key={ri}>
                      {headers.map((_, ci) => (
                        <td key={ci} style={aligns[ci] ? { textAlign: aligns[ci] } : undefined}>
                          {renderInline(row[ci] ?? "", `td-${tk}-${ri}-${ci}`)}
                        </td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>,
          );
          continue;
        }
      }

      // Blockquote
      if (/^\s*>/.test(line)) {
        const quoteLines: string[] = [];
        while (i < lines.length && /^\s*>/.test(lines[i])) {
          quoteLines.push(lines[i].replace(/^\s*>\s?/, ""));
          i++;
        }
        out.push(
          <blockquote key={blockKey++} className="oa-md-quote">
            <Markdown text={quoteLines.join("\n")} />
          </blockquote>,
        );
        continue;
      }

      // Unordered / Task list (with indentation depth)
      if (/^\s*[-*+]\s+/.test(line)) {
        const items: ListEntry[] = [];
        while (i < lines.length && /^\s*[-*+]\s+/.test(lines[i])) {
          const m = /^(\s*)[-*+]\s+(.*)$/.exec(lines[i])!;
          const indent = Math.floor(m[1].replace(/\t/g, "  ").length / 2);
          const task = /^\[([ xX])\]\s+(.*)$/.exec(m[2]);
          if (task) {
            items.push({ indent, checked: task[1].toLowerCase() === "x", text: task[2] });
          } else {
            items.push({ indent, text: m[2] });
          }
          i++;
        }
        const lk = blockKey++;
        out.push(
          <ul key={lk} className="oa-md-list">
            {items.map((item, idx) => (
              <li
                key={idx}
                className={item.checked !== undefined ? "oa-md-task-item" : undefined}
                style={item.indent > 0 ? { marginLeft: `${Math.min(item.indent, 4) * 16}px` } : undefined}
              >
                {item.checked !== undefined && (
                  <span className={`oa-md-check ${item.checked ? "oa-md-check-done" : ""}`}>
                    {item.checked && <Icon name="check" size={10} />}
                  </span>
                )}
                <span className={item.checked ? "oa-md-task-done" : undefined}>
                  {renderInline(item.text, `ul-${lk}-${idx}`)}
                </span>
              </li>
            ))}
          </ul>,
        );
        continue;
      }

      // Ordered list
      if (/^\s*\d+\.\s+/.test(line)) {
        const items: ListEntry[] = [];
        while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
          const m = /^(\s*)\d+\.\s+(.*)$/.exec(lines[i])!;
          const indent = Math.floor(m[1].replace(/\t/g, "  ").length / 2);
          items.push({ indent, text: m[2] });
          i++;
        }
        const lk = blockKey++;
        out.push(
          <ol key={lk} className="oa-md-list">
            {items.map((item, idx) => (
              <li
                key={idx}
                style={item.indent > 0 ? { marginLeft: `${Math.min(item.indent, 4) * 16}px` } : undefined}
              >
                {renderInline(item.text, `ol-${lk}-${idx}`)}
              </li>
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
        !/^\s*`{3,}/.test(lines[i]) &&
        !/^(#{1,6})\s+/.test(lines[i]) &&
        !/^\s*>/.test(lines[i]) &&
        !/^\s*(?:---+|[*]{3,}|___+)\s*$/.test(lines[i]) &&
        !isListLine(lines[i]) &&
        !(lines[i].includes("|") && i + 1 < lines.length && parseTableAlign(lines[i + 1]) !== null)
      ) {
        paraLines.push(lines[i]);
        i++;
      }
      out.push(
        <p key={blockKey++} className="oa-md-p">
          {renderInline(paraLines.join("\n"), `p-${blockKey}`)}
        </p>,
      );
    }

    return out;
  }, [text]);

  return <div className="oa-markdown">{blocks}</div>;
}
