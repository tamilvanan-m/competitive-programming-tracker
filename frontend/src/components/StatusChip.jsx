export function StatusChip({ value, statusType }) {
  const text = String(value ?? "");

  if (text === "Yes" || text === "Ready" || text === "Complete") {
    return (
      <span className="inline-flex items-center rounded-full bg-status-success-bg px-2.5 py-0.5 text-xs font-semibold text-status-success-ink">
        {text}
      </span>
    );
  }

  if (text === "Check username" || statusType === "INVALID_USER" || text === "Error" && statusType !== "BLOCKED" && statusType !== "TEMP_ERROR") {
    return (
      <span className="inline-flex items-center rounded-full bg-status-error-bg px-2.5 py-0.5 text-xs font-semibold text-status-error-ink">
        {text || "Check username"}
      </span>
    );
  }

  if (
    text === "Partial" ||
    text === "Incomplete" ||
    statusType === "BLOCKED" ||
    statusType === "TEMP_ERROR" ||
    statusType === "INCOMPLETE" ||
    text === "Error"
  ) {
    return (
      <span className="inline-flex items-center rounded-full bg-status-warning-bg px-2.5 py-0.5 text-xs font-semibold text-status-warning-ink">
        {text}
      </span>
    );
  }

  if (
    text === "No" ||
    text === "No rating" ||
    text === "No rating (0)" ||
    text === "Not in sheet" ||
    text === "Not in sheet (0)"
  ) {
    return (
      <span className="inline-flex items-center rounded-full bg-surface-mid px-2.5 py-0.5 text-xs font-semibold text-ink-muted">
        {text}
      </span>
    );
  }

  return <span className="font-semibold text-ink tabular-nums">{text}</span>;
}

export function RankBadge({ rankDisplay, hasError }) {
  if (hasError) {
    return (
      <span className="inline-flex items-center rounded-full bg-status-warning-bg px-2.5 py-0.5 text-xs font-semibold text-status-warning-ink">
        {rankDisplay || "Incomplete"}
      </span>
    );
  }

  if (rankDisplay === "1") {
    return (
      <span className="inline-flex items-center rounded-full bg-rank-gold px-2.5 py-0.5 font-mono text-xs font-bold text-rank-gold-ink tabular-nums">
        #1
      </span>
    );
  }
  if (rankDisplay === "2") {
    return (
      <span className="inline-flex items-center rounded-full bg-rank-silver px-2.5 py-0.5 font-mono text-xs font-bold text-rank-silver-ink tabular-nums">
        #2
      </span>
    );
  }
  if (rankDisplay === "3") {
    return (
      <span className="inline-flex items-center rounded-full bg-rank-bronze px-2.5 py-0.5 font-mono text-xs font-bold text-rank-bronze-ink tabular-nums">
        #3
      </span>
    );
  }

  return <span className="font-mono text-sm font-semibold text-ink tabular-nums">#{rankDisplay}</span>;
}
