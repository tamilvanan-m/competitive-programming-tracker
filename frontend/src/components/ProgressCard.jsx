import { motion } from "framer-motion";

export function ProgressCard({ title, status, doneCount, blockedCount, remainingCount, total, detail }) {
  const completed = doneCount + blockedCount;
  const pct = total > 0 ? Math.round((completed / total) * 100) : 100;

  return (
    <div className="rounded-xl border border-brand/20 bg-brand-tint/60 p-4">
      <div className="flex items-center justify-between gap-2 text-sm font-semibold text-brand-on-tint">
        <span>
          {title}
          {status ? <span className="ml-2 text-xs font-medium opacity-80">&middot; {status}</span> : null}
        </span>
        <span className="font-mono tabular-nums">{pct}%</span>
      </div>

      <div className="mt-2.5 h-2.5 w-full overflow-hidden rounded-full bg-surface-variant">
        <motion.div
          className="h-full rounded-full bg-gradient-to-r from-brand to-brand-container"
          initial={{ width: 0 }}
          animate={{ width: `${pct}%` }}
          transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
        />
      </div>

      <div className="mt-2 flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted tabular-nums">
        <span>
          Done: <strong className="text-ink">{doneCount}</strong> / Blocked:{" "}
          <strong className={blockedCount > 0 ? "text-status-warning" : "text-ink"}>{blockedCount}</strong> / Remaining:{" "}
          <strong className="text-ink">{remainingCount}</strong>
        </span>
        {detail ? <span className="truncate max-w-md">{detail}</span> : null}
      </div>
    </div>
  );
}
