import { useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Play,
  RefreshCw,
  Trash2,
} from "lucide-react";
import { RATE_LIMIT_INFO, getRetryableCount } from "../constants";
import { ProgressCard } from "./ProgressCard";
import { PlatformBadge } from "./StatusChip";

export function PreviewProgressView({
  preview,
  activeJobId,
  selectedFeature, // "contest" | "particular-date" | "date-range" | "ranking"
  activePlatforms,
  selectedContestsByPlatform = {},
  contestTasks,
  contestRunningByPlatform,
  contestError,
  singleDate,
  dateTask,
  dateRunning,
  dateError,
  rangeStart,
  rangeEnd,
  rangeTask,
  rangeRunning,
  rangeError,
  rankingPlatforms = [],
  rankingMetric,
  rankingStartDate,
  rankingEndDate,
  rankingTask,
  rankingRunning,
  rankingError,
  hasStartedCurrentMode,
  canStart,
  starting,
  onStartFetch,
  onRetryContestPlatform,
  onRetryAllContestFailed,
  onRetryDate,
  onRetryRange,
  onRetryRanking,
  onBackToSetup,
  onGoToResults,
  onClearSession,
}) {
  const [warningsOpen, setWarningsOpen] = useState(false);

  const tempDeleted = Boolean(preview && !activeJobId);
  const students = preview?.students || [];
  const warnings = preview?.warnings || [];
  const parsedPlatforms = preview?.selectedPlatforms || [];

  const displayPlatforms =
    selectedFeature === "contest"
      ? activePlatforms
      : selectedFeature === "particular-date" || selectedFeature === "date-range"
        ? ["Codeforces"]
        : rankingPlatforms.filter((p) => parsedPlatforms.includes(p));

  // Build concise subtitle context matching reference HTML
  let contextSummary = "";
  let contextTooltip = "";
  if (selectedFeature === "contest") {
    const allSelected = displayPlatforms.flatMap((p) => selectedContestsByPlatform[p] || []);
    if (allSelected.length === 1) {
      contextSummary = `Contest: ${allSelected[0].contestTitle}`;
      contextTooltip = allSelected[0].contestTitle;
    } else if (allSelected.length > 1) {
      contextSummary = `Contests: ${allSelected.length} selected across ${displayPlatforms.length} platform${displayPlatforms.length === 1 ? "" : "s"}`;
      contextTooltip = allSelected.map((c) => `${c.platform}: ${c.contestTitle}`).join("\n");
    } else {
      contextSummary = "No contests selected";
    }
  } else if (selectedFeature === "particular-date") {
    contextSummary = `Particular Date: Codeforces (${singleDate || "—"} IST)`;
  } else if (selectedFeature === "date-range") {
    contextSummary = `Date Range: Codeforces (${rangeStart || "—"} to ${rangeEnd || "—"} IST)`;
  } else {
    const metricLabel =
      rankingMetric === "RATING"
        ? "Rating"
        : rankingMetric === "SOLVED_ALL_TIME"
          ? "All-time solved"
          : `Date range solved (${rankingStartDate || "—"} to ${rankingEndDate || "—"})`;
    contextSummary = `Ranking: ${metricLabel}`;
  }

  let totalRetryable = 0;
  let anyRunning = false;
  let anyCompleted = false;
  let runError = "";

  if (selectedFeature === "contest") {
    runError = contestError;
    if (hasStartedCurrentMode) {
      displayPlatforms.forEach((p) => {
        totalRetryable += getRetryableCount(contestTasks[p]);
        if (contestRunningByPlatform[p]) anyRunning = true;
        if (contestTasks[p]?.status === "COMPLETED") anyCompleted = true;
      });
    }
  } else if (selectedFeature === "particular-date") {
    runError = dateError;
    if (hasStartedCurrentMode) {
      totalRetryable = getRetryableCount(dateTask);
      anyRunning = dateRunning;
      anyCompleted = dateTask?.status === "COMPLETED";
    }
  } else if (selectedFeature === "date-range") {
    runError = rangeError;
    if (hasStartedCurrentMode) {
      totalRetryable = getRetryableCount(rangeTask);
      anyRunning = rangeRunning;
      anyCompleted = rangeTask?.status === "COMPLETED";
    }
  } else if (selectedFeature === "ranking") {
    runError = rankingError;
    if (hasStartedCurrentMode) {
      totalRetryable = rankingTask?.ranking?.totalRetryableCount ?? 0;
      anyRunning = rankingRunning;
      anyCompleted = rankingTask?.status === "COMPLETED";
    }
  }

  function handleRetryAll() {
    if (selectedFeature === "contest") onRetryAllContestFailed();
    else if (selectedFeature === "particular-date") onRetryDate();
    else if (selectedFeature === "date-range") onRetryRange();
    else if (selectedFeature === "ranking") onRetryRanking();
  }

  function countHandlesForPlatform(platform) {
    return students.filter((s) => {
      const u = s.usernames?.[platform];
      return Boolean(u && String(u).trim());
    }).length;
  }

  const missingUsernameCount = students.filter((student) =>
    displayPlatforms.some((platform) => {
      const uname = student.usernames?.[platform];
      return !uname || !String(uname).trim();
    })
  ).length;
  const flaggedNonMissingCount = students.filter((student) => {
    const hasMissing = displayPlatforms.some((platform) => {
      const uname = student.usernames?.[platform];
      return !uname || !String(uname).trim();
    });
    return !hasMissing && student.issues && student.issues.length > 0;
  }).length;
  const readyCount = Math.max(0, students.length - missingUsernameCount - flaggedNonMissingCount);

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col gap-6"
    >
      {/* Header & Primary Actions (matching 2__preview_progress.html) */}
      <section className="flex flex-col md:flex-row md:items-end justify-between gap-4">
        <div className="min-w-0">
          <h1 className="font-headline text-[28px] leading-9 font-bold tracking-tight text-ink">
            Preview &amp; Fetch Progress
          </h1>
          <p className="mt-1 text-sm text-ink-muted tabular-nums" title={contextTooltip || undefined}>
            Tracking {students.length} student{students.length === 1 ? "" : "s"}
            {preview?.filename ? (
              <>
                {" "}from <span className="font-mono text-ink">{preview.filename}</span>
              </>
            ) : null}
            {contextSummary ? ` · ${contextSummary}` : ""}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={onBackToSetup}
            className="cp-btn-secondary min-h-[40px] py-2"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to Setup</span>
          </button>

          {hasStartedCurrentMode && totalRetryable > 0 && !tempDeleted ? (
            <button
              type="button"
              disabled={anyRunning}
              onClick={handleRetryAll}
              className="cp-btn-secondary min-h-[40px] py-2 text-xs"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${anyRunning ? "animate-spin" : ""}`} aria-hidden="true" />
              <span>Retry all failed ({totalRetryable})</span>
            </button>
          ) : null}

          {!hasStartedCurrentMode ? (
            <button
              type="button"
              disabled={!canStart || starting}
              onClick={onStartFetch}
              className="cp-btn-primary min-h-[40px] py-2"
            >
              <Play className="h-4 w-4" aria-hidden="true" />
              <span>
                {starting
                  ? "Starting..."
                  : selectedFeature === "ranking"
                    ? "Compute Ranking"
                    : "Start Fetch"}
              </span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          ) : (
            <button
              type="button"
              disabled={!anyCompleted}
              onClick={onGoToResults}
              className="cp-btn-primary min-h-[40px] py-2"
            >
              <span>View Results</span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          )}
        </div>
      </section>

      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-warning/30 bg-warning-container px-4 py-3 text-sm text-on-warning-container"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>
            <strong>Temp file deleted after export.</strong> Go back to <strong>Upload &amp; Setup</strong> to re-upload your{" "}
            <code className="font-mono text-xs">.xlsx</code> before starting another fetch.
          </span>
        </div>
      ) : null}

      {runError ? (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-xl border border-error/30 bg-error-container px-4 py-3 text-sm text-on-error-container"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{runError}</span>
        </div>
      ) : null}

      {warnings.length > 0 ? (
        <div className="rounded-xl border border-warning/30 bg-warning-container text-on-warning-container">
          <button
            type="button"
            aria-expanded={warningsOpen}
            onClick={() => setWarningsOpen((v) => !v)}
            className="flex w-full items-center justify-between gap-2 px-4 py-2.5 text-left text-xs font-semibold"
          >
            <span className="flex items-center gap-2">
              <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Warnings found in uploaded file ({warnings.length})</span>
            </span>
            {warningsOpen ? (
              <ChevronUp className="h-4 w-4 shrink-0" aria-hidden="true" />
            ) : (
              <ChevronDown className="h-4 w-4 shrink-0" aria-hidden="true" />
            )}
          </button>
          {warningsOpen ? (
            <ul className="border-t border-warning/20 px-8 py-2.5 list-disc space-y-1 text-xs">
              {warnings.map((w, idx) => (
                <li key={idx}>{w}</li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}

      {/* Per-Platform Fetch Progress (horizontal bar for 1 platform; 1/3-width cards for 2-3) */}
      {displayPlatforms.length > 0 ? (() => {
        const isSinglePlatform = displayPlatforms.length === 1;
        const cardLayout = isSinglePlatform ? "bar" : "card";
        return (
        <section
          aria-label="Platform fetch progress"
          className={isSinglePlatform ? "w-full flex flex-col gap-4" : "cp-progress-grid"}
        >
          {displayPlatforms.map((platform) => {
            const handleCount = countHandlesForPlatform(platform);

            if (!hasStartedCurrentMode) {
              const selectedCount =
                selectedFeature === "contest" ? (selectedContestsByPlatform[platform] || []).length : 0;
              return (
                <ProgressCard
                  key={platform}
                  platform={platform}
                  title={platform}
                  status="IDLE"
                  doneCount={0}
                  blockedCount={0}
                  remainingCount={handleCount}
                  total={handleCount}
                  subLabel={
                    selectedFeature === "contest" && selectedCount > 0
                      ? `${selectedCount} contest${selectedCount === 1 ? "" : "s"} selected`
                      : undefined
                  }
                  detail="Ready to fetch"
                  retryableCount={0}
                  retrying={false}
                  onRetry={() => {}}
                  layout={cardLayout}
                />
              );
            }

            if (selectedFeature === "contest") {
              const t = contestTasks[platform];
              const total = t?.total || handleCount;
              const completed = t?.completed || 0;
              const blocked = t?.blockedCount || 0;
              const done = Math.max(0, completed - blocked);
              const remaining = Math.max(0, total - completed);
              const retryable = getRetryableCount(t);
              const isRunning = Boolean(contestRunningByPlatform[platform]);

              return (
                <ProgressCard
                  key={platform}
                  platform={platform}
                  title={platform}
                  status={t?.status || "IDLE"}
                  doneCount={done}
                  blockedCount={blocked}
                  remainingCount={remaining}
                  total={total}
                  subLabel={
                    t?.contestsTotal > 0
                      ? `${t.contestsProcessed ?? 0} of ${t.contestsTotal} contests processed`
                      : undefined
                  }
                  detail={
                    isRunning
                      ? t?.currentStudent
                      : t?.status === "FAILED"
                        ? t?.errorMessage || "Task failed"
                        : t?.contestName || "Ready to fetch"
                  }
                  retryableCount={retryable}
                  retrying={isRunning}
                  onRetry={() => onRetryContestPlatform(platform)}
                  layout={cardLayout}
                />
              );
            }

            if (selectedFeature === "particular-date" || selectedFeature === "date-range") {
              const t = selectedFeature === "particular-date" ? dateTask : rangeTask;
              const running = selectedFeature === "particular-date" ? dateRunning : rangeRunning;
              const onRetry = selectedFeature === "particular-date" ? onRetryDate : onRetryRange;
              const total = t?.total || handleCount;
              const completed = t?.completed || 0;
              const blocked = t?.blockedCount || 0;
              const done = Math.max(0, completed - blocked);
              const remaining = Math.max(0, total - completed);
              return (
                <ProgressCard
                  key={platform}
                  platform={platform}
                  title={t?.contestName || platform}
                  status={t?.status || "IDLE"}
                  doneCount={done}
                  blockedCount={blocked}
                  remainingCount={remaining}
                  total={total}
                  detail={running ? t?.currentStudent : t?.status === "FAILED" ? t?.errorMessage : t?.contestName}
                  retryableCount={getRetryableCount(t)}
                  retrying={running}
                  onRetry={onRetry}
                  layout={cardLayout}
                />
              );
            }

            const p = rankingTask?.platformProgress?.[platform] || {};
            return (
              <ProgressCard
                key={platform}
                platform={platform}
                title={platform}
                status={p.status || "IDLE"}
                doneCount={p.doneCount || 0}
                blockedCount={p.blockedCount || 0}
                remainingCount={p.remaining ?? handleCount}
                total={p.total || handleCount}
                detail={p.status === "RUNNING" ? p.currentStudent : null}
                retryableCount={
                  p.retryableCount ??
                  (rankingTask?.ranking?.platformRows?.[platform] || []).filter(
                    (r) =>
                      r.cellStatusByPlatform?.[platform] === "BLOCKED" ||
                      r.cellStatusByPlatform?.[platform] === "TEMP_ERROR"
                  ).length
                }
                retrying={rankingRunning}
                onRetry={onRetryRanking}
                layout={cardLayout}
              />
            );
          })}
        </section>
        );
      })() : null}

      {/* Full-Width Student Preview Table Section (matching 2__preview_progress.html) */}
      {students.length > 0 ? (
        <section className="flex flex-col gap-2.5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
            <h2 className="font-title text-lg font-semibold text-ink">Student Preview</h2>
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center rounded-full border border-outline-variant bg-card px-3 py-1 text-xs font-semibold text-ink tabular-nums">
                Total: {students.length}
              </span>
              <span className="inline-flex items-center rounded-full bg-success-container px-3 py-1 text-xs font-semibold text-on-success-container tabular-nums">
                Ready: {readyCount}
              </span>
              <span className="inline-flex items-center rounded-full bg-warning-container px-3 py-1 text-xs font-semibold text-on-warning-container tabular-nums">
                Missing Username: {missingUsernameCount}
              </span>
              {flaggedNonMissingCount > 0 ? (
                <span className="inline-flex items-center rounded-full bg-error-container px-3 py-1 text-xs font-semibold text-on-error-container tabular-nums">
                  Flagged: {flaggedNonMissingCount}
                </span>
              ) : null}
            </div>
          </div>

          <div className="w-full overflow-x-auto rounded-2xl border border-outline-variant bg-card shadow-card">
            <table className="w-full border-collapse text-left">
              <thead className="border-b border-outline-variant bg-surface-low">
                <tr>
                  <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                    Register No.
                  </th>
                  <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                    Student Name
                  </th>
                  {displayPlatforms.map((platform) => (
                    <th key={platform} scope="col" className="px-4 py-3 whitespace-nowrap">
                      <PlatformBadge platform={platform} />
                    </th>
                  ))}
                  <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                    Status
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/60">
                {students.map((student) => {
                  const hasMissing = displayPlatforms.some((platform) => {
                    const uname = student.usernames?.[platform];
                    return !uname || !String(uname).trim();
                  });
                  const otherIssues = student.issues && student.issues.length > 0 ? student.issues : [];

                  return (
                    <tr
                      key={student.registerNumber}
                      className="transition-colors duration-150 hover:bg-surface-low/70"
                    >
                      <td className="px-4 py-2.5 whitespace-nowrap">
                        <span className="font-mono text-xs font-medium text-ink tabular-nums">
                          {student.registerNumber}
                        </span>
                      </td>
                      <td className="px-4 py-2.5 whitespace-nowrap text-sm text-ink">
                        {student.displayName}
                      </td>
                      {displayPlatforms.map((platform) => {
                        const hasKey = Object.prototype.hasOwnProperty.call(student.usernames || {}, platform);
                        const uname = hasKey ? student.usernames[platform] : "";
                        const clean = uname ? String(uname).trim() : "";
                        if (!clean) {
                          return (
                            <td key={platform} className="px-4 py-2.5 whitespace-nowrap">
                              <span
                                className="font-mono text-xs text-warning"
                                title={hasKey ? "Blank username in sheet" : "Student not found in platform sheet"}
                              >
                                &mdash; missing &mdash;
                              </span>
                            </td>
                          );
                        }
                        return (
                          <td key={platform} className="px-4 py-2.5 whitespace-nowrap">
                            <span className="font-mono text-xs text-ink-muted">{clean}</span>
                          </td>
                        );
                      })}
                      <td className="px-4 py-2.5 whitespace-nowrap">
                        {hasMissing ? (
                          <span
                            className="inline-flex items-center gap-1 rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container whitespace-nowrap"
                            title={otherIssues.length > 0 ? otherIssues.join("; ") : undefined}
                          >
                            <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                            <span>Partial handles</span>
                          </span>
                        ) : otherIssues.length > 0 ? (
                          <span
                            className="inline-flex items-center gap-1 rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container whitespace-nowrap"
                            title={otherIssues.join("; ")}
                          >
                            <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                            <span className="max-w-[200px] truncate">{otherIssues.join("; ")}</span>
                          </span>
                        ) : (
                          <span className="inline-flex items-center gap-1 rounded-full bg-success-container px-2.5 py-0.5 text-xs font-semibold text-on-success-container whitespace-nowrap">
                            <CheckCircle2 className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                            <span>Ready</span>
                          </span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
            <p className="tabular-nums">
              Showing {students.length} of {students.length} student{students.length === 1 ? "" : "s"}
              {preview?.filename ? ` from ${preview.filename}` : ""}
            </p>
            <div className="flex flex-wrap items-center gap-3">
              <span
                className="font-mono text-[11px] text-ink-subtle"
                title={RATE_LIMIT_INFO.map((r) => `${r.platform}: ${r.delay} (${r.detail})`).join("\n")}
              >
                Pacing:{" "}
                {RATE_LIMIT_INFO.filter((r) => displayPlatforms.includes(r.platform))
                  .map((r) => `${r.platform} ${r.delay.replace(" between requests", "").replace(" + up to ", "+")}`)
                  .join(" · ")}
              </span>
              {onClearSession ? (
                <button
                  type="button"
                  onClick={onClearSession}
                  className="inline-flex items-center gap-1 text-xs font-medium text-ink-subtle hover:text-error transition-colors"
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Clear temp file</span>
                </button>
              ) : null}
            </div>
          </div>
        </section>
      ) : null}
    </motion.div>
  );
}
