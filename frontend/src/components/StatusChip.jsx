import { PLATFORM_META } from "../constants";

export function PlatformDot({ platform, className = "" }) {
  const meta = PLATFORM_META[platform];
  if (!meta) return null;
  return (
    <span
      className={`inline-block h-2 w-2 rounded-full shrink-0 ${meta.dotClass} ${className}`}
      aria-hidden="true"
    />
  );
}

export function PlatformBadge({ platform, compact = false }) {
  const meta = PLATFORM_META[platform];
  if (!meta) return <span>{platform}</span>;
  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded px-2 py-1 text-xs font-semibold leading-none whitespace-nowrap ${meta.badgeClass}`}
    >
      <img
        src={meta.logo}
        alt=""
        aria-hidden="true"
        className={`${meta.logoClass} bg-white/95`}
      />
      <span>{compact ? meta.short : platform}</span>
    </span>
  );
}

export function StatusChip({ value, statusType }) {
  const text = String(value ?? "");

  if (text === "Yes" || text === "Ready" || text === "Parsed" || text === "Complete" || text === "Completed") {
    return (
      <span className="inline-flex items-center rounded-full bg-success-container px-2.5 py-0.5 text-xs font-semibold text-on-success-container whitespace-nowrap">
        {text}
      </span>
    );
  }

  if (
    text === "Check username" ||
    statusType === "INVALID_USER" ||
    (text === "Error" && statusType !== "BLOCKED" && statusType !== "TEMP_ERROR")
  ) {
    return (
      <span className="inline-flex items-center rounded-full bg-error-container px-2.5 py-0.5 text-xs font-semibold text-on-error-container whitespace-nowrap">
        {text || "Check username"}
      </span>
    );
  }

  if (statusType === "BLOCKED" || statusType === "TEMP_ERROR" || text === "Blocked" || text === "Temp error") {
    return (
      <span className="inline-flex items-center rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container whitespace-nowrap">
        {text || (statusType === "BLOCKED" ? "Blocked" : "Temp error")}
      </span>
    );
  }

  if (text === "Partial" || text === "Incomplete" || text === "Pending" || statusType === "INCOMPLETE") {
    return (
      <span className="inline-flex items-center rounded-full bg-info-container px-2.5 py-0.5 text-xs font-semibold text-on-info-container whitespace-nowrap">
        {text || "Incomplete"}
      </span>
    );
  }

  if (
    text === "No" ||
    text === "No rating" ||
    text === "No rating (0)" ||
    text === "Not in sheet" ||
    text === "Not in sheet (0)" ||
    text === "Blank" ||
    text === "—"
  ) {
    return (
      <span className="inline-flex items-center rounded-full border border-outline-variant bg-surface-container px-2.5 py-0.5 text-xs font-medium text-ink-muted whitespace-nowrap">
        {text}
      </span>
    );
  }

  return <span className="font-mono text-sm font-semibold text-ink tabular-nums">{text}</span>;
}

export function RankBadge({ rankDisplay, hasError }) {
  if (hasError) {
    return (
      <span className="inline-flex items-center rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container whitespace-nowrap">
        {rankDisplay || "Partial"}
      </span>
    );
  }

  if (rankDisplay === "1") {
    return (
      <span className="inline-flex h-7 min-w-[28px] items-center justify-center rounded-md bg-rank-gold px-1.5 font-mono text-xs font-bold text-on-rank-gold tabular-nums">
        1
      </span>
    );
  }
  if (rankDisplay === "2") {
    return (
      <span className="inline-flex h-7 min-w-[28px] items-center justify-center rounded-md bg-rank-silver px-1.5 font-mono text-xs font-bold text-on-rank-silver tabular-nums">
        2
      </span>
    );
  }
  if (rankDisplay === "3") {
    return (
      <span className="inline-flex h-7 min-w-[28px] items-center justify-center rounded-md bg-rank-bronze px-1.5 font-mono text-xs font-bold text-on-rank-bronze tabular-nums">
        3
      </span>
    );
  }

  return (
    <span className="inline-flex h-7 min-w-[28px] items-center justify-center rounded-md px-1.5 font-mono text-xs font-semibold text-ink-muted tabular-nums">
      {rankDisplay}
    </span>
  );
}

export function ScoreBar({ value, max = 100, colorClass = "bg-primary" }) {
  const numeric = Number(value);
  const pct = max > 0 && Number.isFinite(numeric) ? Math.min(100, Math.max(0, (numeric / max) * 100)) : 0;
  return (
    <div className="h-1.5 w-24 sm:w-32 overflow-hidden rounded-full bg-surface-high" aria-hidden="true">
      <div
        className={`h-full rounded-full transition-all duration-300 ease-out ${colorClass}`}
        style={{ width: `${pct}%` }}
      />
    </div>
  );
}
