import {
  useEffect,
  useRef,
  useState,
  type ClipboardEvent,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { onHostMessage, requestHost } from "../bridge/client";
import type { AgentCommand, AgentImage, ProjectFileMatch } from "../bridge/types";
import { Icon } from "./Icons";

type PopupState =
  | { kind: "files"; start: number; query: string; items: ProjectFileMatch[] }
  | { kind: "commands"; start: number; query: string; items: AgentCommand[] }
  | null;

const MENTION_EXTRACT_RE = /@([./~a-zA-Z0-9_-]+(?:\/[a-zA-Z0-9._-]+)*(?:\.[a-zA-Z0-9]+)?(?:#L\d+(?:-\d+)?)?)/g;

export function extractReferencedFiles(text: string): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  MENTION_EXTRACT_RE.lastIndex = 0;
  let m: RegExpExecArray | null;
  while ((m = MENTION_EXTRACT_RE.exec(text)) !== null) {
    const clean = m[1].split("#")[0];
    if (clean && !seen.has(clean)) {
      seen.add(clean);
      out.push(clean);
    }
  }
  return out;
}

function readImageFile(file: File): Promise<AgentImage | null> {
  return new Promise((resolve) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = typeof reader.result === "string" ? reader.result : "";
      const comma = result.indexOf(",");
      if (comma < 0) return resolve(null);
      resolve({
        mimeType: file.type || "image/png",
        data: result.slice(comma + 1),
        name: file.name || "image.png",
      });
    };
    reader.onerror = () => resolve(null);
    reader.readAsDataURL(file);
  });
}

export function ComposerInput({
  value,
  onChange,
  images,
  onImagesChange,
  commands,
  placeholder,
  rows = 2,
  disabled = false,
  canAttachImages = true,
  sendWith = "enter",
  onSubmit,
  toolbarLeft,
  toolbarRight,
}: {
  value: string;
  onChange: (next: string) => void;
  images: AgentImage[];
  onImagesChange: (next: AgentImage[]) => void;
  commands: AgentCommand[];
  placeholder: string;
  rows?: number;
  disabled?: boolean;
  canAttachImages?: boolean;
  sendWith?: "enter" | "mod-enter";
  onSubmit: () => void;
  toolbarLeft?: ReactNode;
  toolbarRight?: ReactNode;
}) {
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const popupRef = useRef<HTMLDivElement>(null);
  const [popup, setPopup] = useState<PopupState>(null);
  const [activeIndex, setActiveIndex] = useState(0);
  const searchTimer = useRef<number | null>(null);
  const searchSeq = useRef(0);

  useEffect(() => {
    return onHostMessage((msg) => {
      if (msg.type === "focusComposer") {
        textareaRef.current?.focus();
      } else if (msg.type === "insertContext") {
        const snippet = msg.payload.snippet.trim();
        if (!snippet) return;
        const el = textareaRef.current;
        const next = value.trim().length > 0 ? `${value.trimEnd()} ${snippet} ` : `${snippet} `;
        onChange(next);
        window.requestAnimationFrame(() => {
          el?.focus();
          el?.setSelectionRange(next.length, next.length);
        });
      }
    });
  }, [value, onChange]);

  useEffect(() => {
    const container = popupRef.current;
    if (!container || !popup) return;
    const item = container.children[activeIndex] as HTMLElement | undefined;
    if (!item) return;
    const itemTop = item.offsetTop;
    const itemBottom = itemTop + item.offsetHeight;
    const viewTop = container.scrollTop;
    const viewBottom = viewTop + container.clientHeight;
    if (itemTop - 4 < viewTop) {
      container.scrollTop = Math.max(0, itemTop - 4);
    } else if (itemBottom + 4 > viewBottom) {
      container.scrollTop = itemBottom + 4 - container.clientHeight;
    }
  }, [activeIndex, popup]);

  useEffect(() => {
    return () => {
      if (searchTimer.current !== null) window.clearTimeout(searchTimer.current);
    };
  }, []);

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = "auto";
    const max = 200;
    const min = rows <= 2 ? 36 : 72;
    el.style.height = `${Math.min(Math.max(el.scrollHeight, min), max)}px`;
  }, [value, rows]);

  const updateCompletion = (text: string, caret: number) => {
    const before = text.slice(0, caret);

    // `/` slash command at start of line or after whitespace
    const cmdMatch = /(?:^|\s)\/([^\s/]*)$/.exec(before);
    if (cmdMatch && commands.length > 0) {
      const query = cmdMatch[1].toLowerCase();
      const start = before.length - cmdMatch[1].length - 1;
      const items = commands.filter(
        (c) =>
          c.name.toLowerCase().includes(query) ||
          c.description.toLowerCase().includes(query),
      );
      if (items.length > 0) {
        setPopup({ kind: "commands", start, query, items: items.slice(0, 12) });
        setActiveIndex(0);
        return;
      }
    }

    // `@` file mention
    const fileMatch = /(?:^|\s)@([^\s@]*)$/.exec(before);
    if (fileMatch) {
      const query = fileMatch[1];
      const start = before.length - query.length - 1;
      if (searchTimer.current !== null) window.clearTimeout(searchTimer.current);
      const seq = ++searchSeq.current;
      searchTimer.current = window.setTimeout(() => {
        void requestHost<ProjectFileMatch[]>((id) => ({
          type: "searchFiles",
          id,
          query,
        }))
          .then((items) => {
            if (seq !== searchSeq.current) return;
            if (items.length === 0) {
              setPopup(null);
            } else {
              setPopup({ kind: "files", start, query, items });
              setActiveIndex(0);
            }
          })
          .catch(() => {
            if (seq === searchSeq.current) setPopup(null);
          });
      }, 100);
      return;
    }

    setPopup(null);
  };

  const applySelection = (index: number) => {
    if (!popup) return;
    const el = textareaRef.current;
    const caret = el?.selectionStart ?? value.length;
    let replacement = "";
    if (popup.kind === "files") {
      const item = popup.items[index];
      if (!item) return;
      replacement = `@${item.path} `;
    } else {
      const item = popup.items[index];
      if (!item) return;
      replacement = `/${item.name} `;
    }
    const next = value.slice(0, popup.start) + replacement + value.slice(caret);
    const nextCaret = popup.start + replacement.length;
    onChange(next);
    setPopup(null);
    window.requestAnimationFrame(() => {
      el?.focus();
      el?.setSelectionRange(nextCaret, nextCaret);
    });
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (popup && popup.items.length > 0) {
      if (e.key === "ArrowDown") {
        e.preventDefault();
        setActiveIndex((i) => (i + 1) % popup.items.length);
        return;
      }
      if (e.key === "ArrowUp") {
        e.preventDefault();
        setActiveIndex((i) => (i - 1 + popup.items.length) % popup.items.length);
        return;
      }
      if (e.key === "Enter" || e.key === "Tab") {
        e.preventDefault();
        applySelection(activeIndex);
        return;
      }
      if (e.key === "Escape") {
        e.preventDefault();
        setPopup(null);
        return;
      }
    }
    if (sendWith === "mod-enter") {
      if (e.key === "Enter" && (e.metaKey || e.ctrlKey)) {
        e.preventDefault();
        onSubmit();
      }
    } else if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      onSubmit();
    }
  };

  const handlePaste = (e: ClipboardEvent<HTMLTextAreaElement>) => {
    if (!canAttachImages) return;
    const files = Array.from(e.clipboardData.items)
      .filter((item) => item.kind === "file" && item.type.startsWith("image/"))
      .map((item) => item.getAsFile())
      .filter((f): f is File => f !== null);
    if (files.length === 0) return;
    e.preventDefault();
    void Promise.all(files.map(readImageFile)).then((loaded) => {
      const valid = loaded.filter((img): img is AgentImage => img !== null);
      if (valid.length > 0) onImagesChange([...images, ...valid]);
    });
  };

  const handlePickFiles = (files: FileList | null) => {
    if (!files || files.length === 0) return;
    const imgs = Array.from(files).filter((f) => f.type.startsWith("image/"));
    void Promise.all(imgs.map(readImageFile)).then((loaded) => {
      const valid = loaded.filter((img): img is AgentImage => img !== null);
      if (valid.length > 0) onImagesChange([...images, ...valid]);
    });
  };

  return (
    <div className="oa-composer-anchor">
      {popup && popup.items.length > 0 && (
        <div ref={popupRef} className="oa-popup" role="listbox">
          {popup.kind === "files"
            ? popup.items.map((item, idx) => (
                <button
                  key={item.path}
                  type="button"
                  role="option"
                  aria-selected={idx === activeIndex}
                  className={`oa-popup-item ${idx === activeIndex ? "oa-popup-active" : ""}`}
                  onMouseDown={(e) => {
                    e.preventDefault();
                    applySelection(idx);
                  }}
                >
                  <span className="oa-popup-name">{item.name}</span>
                  <span className="oa-popup-desc">{item.path}</span>
                </button>
              ))
            : popup.items.map((cmd, idx) => (
                <button
                  key={cmd.name}
                  type="button"
                  role="option"
                  aria-selected={idx === activeIndex}
                  className={`oa-popup-item ${idx === activeIndex ? "oa-popup-active" : ""}`}
                  onMouseDown={(e) => {
                    e.preventDefault();
                    applySelection(idx);
                  }}
                >
                  <span className="oa-popup-name">
                    /{cmd.name}
                    {cmd.source === "skill" ? " (skill)" : ""}
                  </span>
                  <span className="oa-popup-desc">{cmd.description || cmd.hint || ""}</span>
                </button>
              ))}
        </div>
      )}

      <div className="oa-composer">
        {images.length > 0 && (
          <div className="oa-image-strip">
            {images.map((img, idx) => (
              <div key={idx} className="oa-image-chip">
                <img
                  src={`data:${img.mimeType};base64,${img.data}`}
                  alt={img.name ?? "attachment"}
                />
                <button
                  type="button"
                  className="oa-image-remove"
                  aria-label="移除图片"
                  onClick={() => onImagesChange(images.filter((_, i) => i !== idx))}
                >
                  ×
                </button>
              </div>
            ))}
          </div>
        )}

        <textarea
          ref={textareaRef}
          className="oa-textarea"
          rows={rows}
          disabled={disabled}
          placeholder={placeholder}
          value={value}
          onChange={(e) => {
            const next = e.target.value;
            onChange(next);
            updateCompletion(next, e.target.selectionStart ?? next.length);
          }}
          onKeyDown={handleKeyDown}
          onPaste={handlePaste}
          onBlur={() => {
            window.setTimeout(() => setPopup(null), 120);
          }}
        />

        <div className="oa-composer-footer">
          <div className="oa-composer-tools">
            {canAttachImages && (
              <>
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="image/png,image/jpeg,image/gif,image/webp"
                  multiple
                  hidden
                  onChange={(e) => {
                    handlePickFiles(e.target.files);
                    e.target.value = "";
                  }}
                />
                <button
                  type="button"
                  className="oa-composer-icon-btn"
                  disabled={disabled}
                  aria-label="附加图片"
                  title="附加图片（也可直接粘贴剪贴板图片）"
                  onClick={() => fileInputRef.current?.click()}
                >
                  <Icon name="plus" size={15} />
                </button>
                <span className="oa-composer-divider" />
              </>
            )}
            {toolbarLeft}
          </div>
          <div className="oa-composer-btns">{toolbarRight}</div>
        </div>
      </div>
    </div>
  );
}
