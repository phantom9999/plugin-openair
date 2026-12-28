import { useEffect, useRef } from "react";

export function FindBar({
  query,
  onQueryChange,
  matchCount,
  currentIndex,
  onPrev,
  onNext,
  onClose,
}: {
  query: string;
  onQueryChange: (q: string) => void;
  matchCount: number;
  currentIndex: number;
  onPrev: () => void;
  onNext: () => void;
  onClose: () => void;
}) {
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    inputRef.current?.focus();
    inputRef.current?.select();
  }, []);

  return (
    <div className="oa-findbar">
      <input
        ref={inputRef}
        type="text"
        className="oa-find-input"
        placeholder="在对话中查找…"
        value={query}
        onChange={(e) => onQueryChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === "Escape") {
            e.preventDefault();
            onClose();
          } else if (e.key === "Enter") {
            e.preventDefault();
            if (e.shiftKey) onPrev();
            else onNext();
          }
        }}
      />
      <span className="oa-find-count">
        {query.trim() ? (matchCount > 0 ? `${currentIndex + 1} / ${matchCount}` : "无匹配") : ""}
      </span>
      <button type="button" className="oa-btn oa-btn-ghost" onClick={onPrev} disabled={matchCount === 0}>
        ↑
      </button>
      <button type="button" className="oa-btn oa-btn-ghost" onClick={onNext} disabled={matchCount === 0}>
        ↓
      </button>
      <button type="button" className="oa-btn oa-btn-ghost" onClick={onClose}>
        ×
      </button>
    </div>
  );
}
