import { motion } from "framer-motion";
import { AlertCircle, CheckCircle2, Clock, Loader2, RefreshCw } from "lucide-react";
import { PLATFORM_META } from "../constants";
import { PlatformBadge } from "./StatusChip";

const PLATFORM_DELAY_SECONDS = {
  Codeforces: 2.1,
  LeetCode: 1.0,
  CodeChef: 1.2,
};

function formatEta(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return "";
  const totalSec = Math.ceil(seconds);
  if (totalSec < 60) return `about ${totalSec}s left`;
  const mins = Math.floor(totalSec / 60);
  const remSec = totalSec % 60;
  return remSec >= 10 ? `about ${mins} min ${remSec}s left` : `about ${mins} min left`;
}

export function ProgressCard({
  platform,
  title,
  status,
  doneCount = 0,
  blockedCount = 0,
  remainingCount = 0,
  total = 0,
  subLabel,
  detail,
  retryableCount = 0,
  onRetry,
  retrying = false,
  etaSeconds = null,
  layout = "card", // "card" (2-3 platforms) | "bar" (single platform)
}) {
  const meta = PLATFORM_META[platform];
  const completed = doneCount + blockedCount;
  const pct =
    total > 0 ? Math.min(100, Math.round((completed / total) * 100)) : status === "COMPLETED" ? 100 : 0;
  const donePct = total > 0 ? Math.min(100, (doneCount / total) * 100) : status === "COMPLETED" ? 100 : 0;
  const blockedPct = total > 0 ? Math.min(100 - donePct, (blockedCount / total) * 100) : 0;

  const isRunning = status === "RUNNING" || status === "QUEUED";
  const isDone = status === "COMPLETED";
  const isFailed = status === "FAILED";

  const delayPerReq = PLATFORM_DELAY_SECONDS[platform] || 1.5;
  const computedEtaSec =
    etaSeconds != null && Number.isFinite(etaSeconds) && etaSeconds > 0
      ? etaSeconds
      : remainingCount * delayPerReq;
  const etaLabel = isRunning && remainingCount > 0 ? formatEta(computedEtaSec) : "";

  const statusContent = (
    <div
      className="flex items-center gap-1.5 text-xs text-ink-muted min-w-0"
      title={isRunning && detail ? `Fetching ${detail}` : detail || undefined}
    >
      {isRunning ? (
        <>
          <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-primary" aria-hidden="true" />
          <span className="truncate tabular-nums">
            {status === "QUEUED"
              ? "Queued..."
              : etaLabel || (detail ? `Fetching ${detail}` : "Running...")}
          </span>
        </>
      ) : isDone && retryableCount > 0 ? (
        <>
          <AlertCircle className="h-3.5 w-3.5 shrink-0 text-error" aria-hidden="true" />
          <span className="truncate text-error tabular-nums">{retryableCount} failed</span>
        </>
      ) : isDone ? (
        <>
          <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-success" aria-hidden="true" />
          <span className="truncate">Finished</span>
        </>
      ) : isFailed ? (
        <>
          <AlertCircle className="h-3.5 w-3.5 shrink-0 text-error" aria-hidden="true" />
          <span className="truncate text-on-error-container">{detail || "Failed"}</span>
        </>
      ) : (
        <>
          <Clock className="h-3.5 w-3.5 shrink-0 text-ink-subtle" aria-hidden="true" />
          <span className="truncate text-ink-subtle">{detail || "Idle"}</span>
        </>
      )}
    </div>
  );

  const progressBar = (
    <div
      className="h-2.5 w-full overflow-hidden rounded-full bg-surface-high flex"
      role="progressbar"
      aria-valuenow={completed}
      aria-valuemin={0}
      aria-valuemax={total}
      aria-label={`${title || platform} progress`}
    >
      <motion.div
        className={`h-full transition-colors ${isDone && blockedCount === 0 ? "bg-success" : "bg-primary"}`}
        initial={{ width: 0 }}
        animate={{ width: `${donePct}%` }}
        transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
      />
      {blockedCount > 0 ? (
        <motion.div
          className="h-full bg-error"
          initial={{ width: 0 }}
          animate={{ width: `${blockedPct}%` }}
          transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
        />
      ) : null}
    </div>
  );

  const retryButton = onRetry ? (
    <button
      type="button"
      disabled={isRunning || retrying || retryableCount === 0}
      onClick={onRetry}
      title={
        retryableCount === 0
          ? "Only blocked or temporary failures can be retried."
          : `Retry ${retryableCount} retryable failure(s) on ${platform}`
      }
      className={`retry-btn inline-flex shrink-0 items-center justify-center gap-1.5 rounded-xl border border-outline-variant bg-card text-xs font-semibold text-primary whitespace-nowrap transition-colors duration-150 hover:border-primary hover:bg-primary-tint hover:text-on-primary-tint focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary disabled:cursor-not-allowed disabled:opacity-45 ${
        layout === "bar" ? "w-full lg:w-auto px-4 py-2 min-h-[38px]" : "px-3 py-1.5 min-h-[36px]"
      }`}
    >
      <RefreshCw className={`h-3.5 w-3.5 ${isRunning || retrying ? "animate-spin" : ""}`} aria-hidden="true" />
      <span>Retry failed only ({retryableCount})</span>
    </button>
  ) : null;

  if (layout === "bar") {
    return (
      <article className="w-full rounded-2xl border border-outline-variant bg-card px-4 py-3.5 sm:px-5 shadow-card flex flex-col gap-3 lg:flex-row lg:items-center lg:gap-5">
        {/* Platform Badge (with % beside it on narrow screens) */}
        <div className="flex items-center justify-between gap-3 shrink-0 lg:justify-start">
          {meta ? (
            <PlatformBadge platform={platform} />
          ) : (
            <h2 className="font-title text-sm font-semibold text-ink truncate">{title || platform}</h2>
          )}
          <span
            className="lg:hidden font-mono text-sm font-semibold text-primary tabular-nums shrink-0"
            title={total > 0 ? `${completed} of ${total} processed` : undefined}
          >
            {total > 0 || isDone ? `${pct}%` : "0%"}
          </span>
        </div>

        {/* Status / Contest count + Full-width Horizontal Bar */}
        <div className="flex-1 min-w-0 flex flex-col gap-1.5">
          <div className="flex items-center justify-between gap-3 min-w-0">
            <div className="flex items-center gap-2 min-w-0">
              {statusContent}
              {subLabel ? (
                <span className="hidden sm:inline text-xs text-ink-subtle truncate tabular-nums" title={subLabel}>
                  &middot; {subLabel}
                </span>
              ) : null}
            </div>
            <span
              className="hidden lg:inline font-mono text-xs font-semibold text-primary tabular-nums shrink-0"
              title={total > 0 ? `${completed} of ${total} processed` : undefined}
            >
              {total > 0 || isDone ? `${pct}%` : "0%"}
            </span>
          </div>
          {progressBar}
          {subLabel ? (
            <p className="sm:hidden text-xs text-ink-subtle truncate tabular-nums" title={subLabel}>
              {subLabel}
            </p>
          ) : null}
        </div>

        {/* Compact Counter Wells */}
        <div className="grid grid-cols-3 gap-2 shrink-0 lg:flex lg:items-center lg:gap-2">
          <div className="rounded-xl bg-surface-low px-3 py-2 text-center lg:min-w-[78px]">
            <p className="text-[11px] font-semibold text-ink-muted leading-tight">Done</p>
            <p className="mt-0.5 font-headline text-base font-semibold leading-tight text-success tabular-nums">
              {doneCount}
            </p>
          </div>
          <div className="rounded-xl bg-surface-low px-3 py-2 text-center lg:min-w-[78px]">
            <p className="text-[11px] font-semibold text-ink-muted leading-tight">Blocked</p>
            <p
              className={`mt-0.5 font-headline text-base font-semibold leading-tight tabular-nums ${
                blockedCount > 0 ? "text-error" : "text-ink"
              }`}
            >
              {blockedCount}
            </p>
          </div>
          <div className="rounded-xl bg-surface-low px-3 py-2 text-center lg:min-w-[78px]">
            <p className="text-[11px] font-semibold text-ink-muted leading-tight">Remaining</p>
            <p className="mt-0.5 font-headline text-base font-semibold leading-tight text-ink tabular-nums">
              {remainingCount}
            </p>
          </div>
        </div>

        {/* Retry Button */}
        {retryButton}
      </article>
    );
  }

  return (
    <article className="cp-progress-card h-full rounded-2xl border border-outline-variant bg-card p-4 shadow-card flex flex-col justify-between gap-4">
      <div className="flex flex-col gap-3">
        <header className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0">
            {meta ? (
              <PlatformBadge platform={platform} />
            ) : (
              <h2 className="font-title text-sm font-semibold text-ink truncate">{title || platform}</h2>
            )}
          </div>
          <span
            className="font-mono text-sm font-semibold text-primary tabular-nums shrink-0"
            title={total > 0 ? `${completed} of ${total} processed` : undefined}
          >
            {total > 0 || isDone ? `${pct}%` : "0%"}
          </span>
        </header>

        {subLabel ? (
          <p className="text-xs font-medium text-ink-muted tabular-nums -mt-1.5 truncate" title={subLabel}>
            {subLabel}
          </p>
        ) : null}

        {/* Accessible Progress Bar */}
        {progressBar}

        {/* Counter Wells: Done / Blocked / Remaining */}
        <div className="grid grid-cols-3 gap-2 pt-0.5">
          <div className="rounded-xl bg-surface-low px-2 py-2.5 text-center">
            <p className="text-xs font-semibold text-ink-muted">Done</p>
            <p className="mt-0.5 font-headline text-lg font-semibold leading-tight text-success tabular-nums">
              {doneCount}
            </p>
          </div>
          <div className="rounded-xl bg-surface-low px-2 py-2.5 text-center">
            <p className="text-xs font-semibold text-ink-muted">Blocked</p>
            <p
              className={`mt-0.5 font-headline text-lg font-semibold leading-tight tabular-nums ${
                blockedCount > 0 ? "text-error" : "text-ink"
              }`}
            >
              {blockedCount}
            </p>
          </div>
          <div className="rounded-xl bg-surface-low px-2 py-2.5 text-center">
            <p className="text-xs font-semibold text-ink-muted">Remaining</p>
            <p className="mt-0.5 font-headline text-lg font-semibold leading-tight text-ink tabular-nums">
              {remainingCount}
            </p>
          </div>
        </div>
      </div>

      {/* Footer: Status / ETA & Retry button (.retry-btn) */}
      <footer className="pt-2.5 border-t border-outline-variant flex items-center justify-between gap-2 min-h-[44px]">
        {statusContent}
        {retryButton}
      </footer>
    </article>
  );
}
