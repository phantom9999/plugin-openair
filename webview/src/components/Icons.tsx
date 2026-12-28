import type { SVGProps } from "react";

export type IconName =
  | "chevron-right"
  | "chevron-down"
  | "arrow-up"
  | "lock"
  | "refresh"
  | "sliders"
  | "sparkles"
  | "folder"
  | "git-branch"
  | "settings"
  | "file"
  | "edit"
  | "trash"
  | "move"
  | "search"
  | "terminal"
  | "globe"
  | "think"
  | "check"
  | "check-circle"
  | "circle"
  | "dot"
  | "clock"
  | "copy"
  | "branch"
  | "undo"
  | "subagent"
  | "warning"
  | "error"
  | "info"
  | "plus"
  | "arrow-down"
  | "arrow-left"
  | "stop"
  | "send"
  | "diff"
  | "plan"
  | "shield"
  | "wrench";

function IconPaths({ name }: { name: IconName }) {
  switch (name) {
    case "chevron-right":
      return <path d="m6 4 4 4-4 4" />;
    case "chevron-down":
      return <path d="m4.5 6.25 3.5 3.5 3.5-3.5" />;
    case "arrow-up":
      return (
        <>
          <path d="M8 13V3" />
          <path d="m4.25 6.75 3.75-3.75 3.75 3.75" />
        </>
      );
    case "lock":
      return (
        <>
          <rect x="3.5" y="7" width="9" height="6.25" rx="1.5" />
          <path d="M5.5 7V5.25a2.5 2.5 0 0 1 5 0V7" />
        </>
      );
    case "refresh":
      return (
        <>
          <path d="M13 8a5 5 0 1 1-1.3-3.35" />
          <path d="M13 3v3h-3" />
        </>
      );
    case "sliders":
      return (
        <>
          <path d="M3 5h10M3 11h10" />
          <circle cx="6" cy="5" r="1.5" fill="var(--oa-surface)" />
          <circle cx="10.25" cy="11" r="1.5" fill="var(--oa-surface)" />
        </>
      );
    case "sparkles":
      return (
        <>
          <path d="M8 2.25c.35 2.55 1.2 3.4 3.75 3.75-2.55.35-3.4 1.2-3.75 3.75-.35-2.55-1.2-3.4-3.75-3.75 2.55-.35 3.4-1.2 3.75-3.75z" />
          <path d="M12.2 10.2c.18 1.05.55 1.42 1.6 1.6-1.05.18-1.42.55-1.6 1.6-.18-1.05-.55-1.42-1.6-1.6 1.05-.18 1.42-.55 1.6-1.6z" />
        </>
      );
    case "folder":
      return <path d="M2.25 4.25A1 1 0 0 1 3.25 3.25h3l1.35 1.5h5.15a1 1 0 0 1 1 1v6.25a1 1 0 0 1-1 1H3.25a1 1 0 0 1-1-1z" />;
    case "git-branch":
      return (
        <>
          <circle cx="5" cy="4" r="1.5" />
          <circle cx="5" cy="12" r="1.5" />
          <circle cx="11" cy="5.5" r="1.5" />
          <path d="M5 5.5v5" />
          <path d="M11 7c0 2.2-2 2.8-6 3" />
        </>
      );
    case "settings":
      return (
        <>
          <circle cx="8" cy="8" r="2.2" />
          <path d="M8 2.25v1.4M8 12.35v1.4M2.25 8h1.4M12.35 8h1.4M3.93 3.93l1 1M11.07 11.07l1 1M12.07 3.93l-1 1M4.93 11.07l-1 1" />
        </>
      );
    case "file":
      return (
        <>
          <path d="M4.5 2.25h4.75L12 5v8.75H4.5z" />
          <path d="M9.25 2.25V5H12" />
        </>
      );
    case "edit":
      return (
        <>
          <path d="m10.75 2.75 2.5 2.5-7.5 7.5H3.25v-2.5z" />
          <path d="M9.25 4.25 11.75 6.75" />
        </>
      );
    case "trash":
      return (
        <>
          <path d="M3 4.5h10" />
          <path d="M6.25 4.5V3h3.5v1.5" />
          <path d="M4.5 4.5 5 13h6l.5-8.5" />
        </>
      );
    case "move":
      return (
        <>
          <path d="M3 8h9.5" />
          <path d="m9 4.5 3.5 3.5L9 11.5" />
        </>
      );
    case "search":
      return (
        <>
          <circle cx="7" cy="7" r="4.25" />
          <path d="m10.2 10.2 3.05 3.05" />
        </>
      );
    case "terminal":
      return (
        <>
          <path d="m3.5 4.75 3.5 3.25-3.5 3.25" />
          <path d="M8.5 11.25h4" />
        </>
      );
    case "globe":
      return (
        <>
          <circle cx="8" cy="8" r="5.5" />
          <ellipse cx="8" cy="8" rx="2.4" ry="5.5" />
          <path d="M2.5 8h11" />
        </>
      );
    case "think":
      return (
        <>
          <path d="M8 2.25a4 4 0 0 0-2.1 7.4c.38.25.6.66.6 1.1V11h3v-.25c0-.44.22-.85.6-1.1A4 4 0 0 0 8 2.25z" />
          <path d="M6.6 13h2.8" />
        </>
      );
    case "check":
      return <path d="m3.25 8.25 3 3 6.5-6.5" />;
    case "check-circle":
      return (
        <>
          <circle cx="8" cy="8" r="5.5" />
          <path d="m5.5 8.1 1.7 1.7 3.4-3.6" />
        </>
      );
    case "circle":
      return <circle cx="8" cy="8" r="5" />;
    case "dot":
      return <circle cx="8" cy="8" r="2.75" fill="currentColor" stroke="none" />;
    case "clock":
      return (
        <>
          <circle cx="8" cy="8" r="5.5" />
          <path d="M8 5v3.25l2.2 1.3" />
        </>
      );
    case "copy":
      return (
        <>
          <rect x="5.5" y="5.5" width="7.25" height="7.25" rx="1.25" />
          <path d="M10.5 5.5V4a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v5.5a1 1 0 0 0 1 1h1.5" />
        </>
      );
    case "branch":
      return (
        <>
          <circle cx="5" cy="4" r="1.6" />
          <circle cx="5" cy="12" r="1.6" />
          <circle cx="11.2" cy="5.8" r="1.6" />
          <path d="M5 5.6v4.8" />
          <path d="M11.2 7.4c0 2.4-2.2 2.9-6.2 3" />
        </>
      );
    case "undo":
      return (
        <>
          <path d="M6.25 4.25 3 7.5l3.25 3.25" />
          <path d="M3.5 7.5h6a3.5 3.5 0 0 1 0 7H8" />
        </>
      );
    case "subagent":
      return (
        <>
          <rect x="2.75" y="4.25" width="10.5" height="7.5" rx="1.75" />
          <circle cx="6.2" cy="8" r="0.9" fill="currentColor" stroke="none" />
          <circle cx="9.8" cy="8" r="0.9" fill="currentColor" stroke="none" />
          <path d="M8 4.25V2.5" />
        </>
      );
    case "warning":
      return (
        <>
          <path d="M8 2.6 13.75 13H2.25z" />
          <path d="M8 6.5v3" />
          <circle cx="8" cy="11.2" r="0.55" fill="currentColor" stroke="none" />
        </>
      );
    case "error":
      return (
        <>
          <circle cx="8" cy="8" r="5.5" />
          <path d="m6 6 4 4m0-4-4 4" />
        </>
      );
    case "info":
      return (
        <>
          <circle cx="8" cy="8" r="5.5" />
          <path d="M8 7.4v3.2" />
          <circle cx="8" cy="5.2" r="0.55" fill="currentColor" stroke="none" />
        </>
      );
    case "plus":
      return <path d="M8 3.25v9.5M3.25 8h9.5" />;
    case "arrow-down":
      return (
        <>
          <path d="M8 3v10" />
          <path d="m4.25 9.25 3.75 3.75 3.75-3.75" />
        </>
      );
    case "arrow-left":
      return (
        <>
          <path d="M13 8H3" />
          <path d="m6.75 4.25-3.75 3.75 3.75 3.75" />
        </>
      );
    case "stop":
      return <rect x="4.25" y="4.25" width="7.5" height="7.5" rx="1.25" fill="currentColor" stroke="none" />;
    case "send":
      return <path d="m3 3 10.5 5L3 13l1.75-5z" />;
    case "diff":
      return (
        <>
          <path d="M5.5 3.25v5.5M2.75 6h5.5" />
          <path d="M7.75 12h5.5" />
        </>
      );
    case "plan":
      return (
        <>
          <path d="M3 4.5h2m2.5 0H13" />
          <path d="M3 8h2m2.5 0H13" />
          <path d="M3 11.5h2m2.5 0H13" />
        </>
      );
    case "shield":
      return (
        <>
          <path d="M8 2.25 12.75 4v3.9c0 2.95-1.95 4.95-4.75 5.85-2.8-.9-4.75-2.9-4.75-5.85V4z" />
          <path d="M8 5.6v3" />
          <circle cx="8" cy="10.4" r="0.55" fill="currentColor" stroke="none" />
        </>
      );
    case "wrench":
      return (
        <path d="M9.75 3.2a3.3 3.3 0 0 0-3.2 4.15L3 10.9a1.4 1.4 0 0 0 2 2l3.55-3.55a3.3 3.3 0 0 0 4.2-3.15l-1.9 1.9-1.95-.4-.4-1.95 1.9-1.9a3.4 3.4 0 0 0-.65-.65z" />
      );
  }
}

export function Icon({
  name,
  size = 14,
  className,
  ...rest
}: {
  name: IconName;
  size?: number;
} & Omit<SVGProps<SVGSVGElement>, "width" | "height" | "viewBox">) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.45}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
      {...rest}
    >
      <IconPaths name={name} />
    </svg>
  );
}

export function VendorIcon({
  providerId,
  size = 15,
}: {
  providerId: string;
  size?: number;
}) {
  if (providerId.includes("claude")) {
    return (
      <svg width={size} height={size} viewBox="0 0 16 16" fill="none" aria-hidden="true">
        {[0, 36, 72, 108, 144, 180, 216, 252, 288, 324].map((deg, idx) => {
          const rad = ((deg - 90) * Math.PI) / 180;
          const r1 = 1.2;
          const r2 = idx % 2 === 0 ? 6.6 : 5.7;
          return (
            <line
              key={deg}
              x1={8 + Math.cos(rad) * r1}
              y1={8 + Math.sin(rad) * r1}
              x2={8 + Math.cos(rad) * r2}
              y2={8 + Math.sin(rad) * r2}
              stroke="#d97757"
              strokeWidth="1.5"
              strokeLinecap="round"
            />
          );
        })}
      </svg>
    );
  }
  if (providerId.includes("codex")) {
    return (
      <svg width={size} height={size} viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <circle cx="8" cy="8" r="5.5" stroke="currentColor" strokeWidth="1.45" />
        <line x1="5.7" y1="8" x2="10.3" y2="8" stroke="currentColor" strokeWidth="1.45" strokeLinecap="round" />
      </svg>
    );
  }
  if (providerId.includes("antigravity") || providerId.includes("agy")) {
    return (
      <svg width={size} height={size} viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <path
          d="M8 1.6Q9.9 6.1 14.4 8Q9.9 9.9 8 14.4Q6.1 9.9 1.6 8Q6.1 6.1 8 1.6Z"
          fill="var(--oa-accent)"
        />
      </svg>
    );
  }
  return <Icon name="sparkles" size={size} />;
}

export function toolKindIcon(kind?: string | null): IconName {
  switch (kind) {
    case "read":
      return "file";
    case "edit":
      return "edit";
    case "delete":
      return "trash";
    case "move":
      return "move";
    case "search":
      return "search";
    case "execute":
      return "terminal";
    case "fetch":
      return "globe";
    case "think":
      return "think";
    default:
      return "wrench";
  }
}
