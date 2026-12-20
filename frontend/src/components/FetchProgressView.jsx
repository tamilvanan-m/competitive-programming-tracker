import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  Info,
  RefreshCw,
} from "lucide-react";
import { RATE_LIMIT_INFO, getRetryableCount } from "../constants";
import { ProgressCard } from "./ProgressCard";
import { PlatformBadge } from "./StatusChip";

export function FetchProgressView({
  preview,
  activeRunType, // "contest" | "particular-date" | "date-range" | "ranking"
  activeJobId,
  activePlatforms,
  contestTasks,
  contestRunningByPlatform,
  contestError,
  dateTask,
  dateRunning,
  dateError,
  rangeTask,
  rangeRunning,
  rangeError,
  rankingTask,
  rankingRunning,
  rankingError,
  onRetryContestPlatform,
  onRetryAllContestFailed,
  onRetryDate,
  onRetryRange,
  onRetryRanking,
  onBackToPreview,
  onGoToResults,
  onGoToRanking,
}) {
  const tempDeleted = !activeJobId;

  let totalRetryable = 0;
  let anyRunning = false;
  let anyCompleted = false;
  let runError = "";

  if (activeRunType === "contest") {
    runError = contestError;
    activePlatforms.forEach((p) => {
      totalRetryable += getRetryableCount(contestTasks[p]);
      if (contestRunningByPlatform[p]) anyRunning = true;
      if (contestTasks[p]?.status === "COMPLETED") anyCompleted = true;
    });
  } else if (activeRunType === "particular-date") {
    runError = dateError;
    totalRetryable = getRetryableCount(dateTask);
    anyRunning = dateRunning;
    anyCompleted = dateTask?.status === "COMPLETED";
  } else if (activeRunType === "date-range") {
    runError = rangeError;
    totalRetryable = getRetryableCount(rangeTask);
    anyRunning = rangeRunning;
    anyCompleted = rangeTask?.status === "COMPLETED";
  } else if (activeRunType === "ranking") {
    runError = rankingError;
    totalRetryable = rankingTask?.ranking?.totalRetryableCount ?? 0;
    anyRunning = rankingRunning;
    anyCompleted = rankingTask?.status === "COMPLETED";
  }

  function handleRetryAll() {
    if (activeRunType === "contest") onRetryAllContestFailed();
    else if (activeRunType === "particular-date") onRetryDate();
    else if (activeRunType === "date-range") onRetryRange();
    else if (activeRunType === "ranking") onRetryRanking();
  }

  const runLabel =
    activeRunType === "contest"
      ? "Contest Attendance Fetch"
      : activeRunType === "particular-date"
        ? "Particular Date Solved Fetch"
        : activeRunType === "date-range"
          ? "Date Range Solved Fetch"
          : "Batch Ranking Fetch";

  const rankingProgressEntries = Object.entries(rankingTask?.platformProgress || {});
  const displayPlatforms =
    activeRunType === "contest"
      ? activePlatforms
      : activeRunType === "particular-date" || activeRunType === "date-range"
        ? ["Codeforces"]
        : rankingProgressEntries.map(([platform]) => platform);

  const previewStudents = preview?.students || [];
  const missingUsernameCount = previewStudents.filter((student) =>
    displayPlatforms.some((platform) => {
      const uname = student.usernames?.[platform];
      return !uname || !String(uname).trim();
    })
  ).length;
  const flaggedNonMissingCount = previewStudents.filter((student) => {
    const hasMissing = displayPlatforms.some((platform) => {
      const uname = student.usernames?.[platform];
      return !uname || !String(uname).trim();
    });
    return !hasMissing && student.issues && student.issues.length > 0;
  }).length;
  const readyCount = Math.max(0, previewStudents.length - missingUsernameCount - flaggedNonMissingCount);

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col gap-6"
    >
      {/* Header */}
      <section className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-headline text-2xl sm:text-[28px] font-bold tracking-tight text-ink">
            Preview &amp; Fetch Progress
          </h1>
          <p className="mt-1 text-sm text-ink-muted tabular-nums">
            {runLabel}
            {previewStudents.length > 0 ? (
              <>
                {" "}&middot; Tracking {previewStudents.length} student{previewStudents.length === 1 ? "" : "s"}
                {preview?.filename ? (
                  <>
                    {" "}from <span className="font-mono text-ink">{preview.filename}</span>
                  </>
                ) : null}
              </>
            ) : null}
          </p>
        </div>

        <button
          type="button"
          disabled={anyRunning || tempDeleted || totalRetryable === 0}
          onClick={handleRetryAll}
          className="cp-btn-secondary py-2 text-xs"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${anyRunning ? "animate-spin" : ""}`} aria-hidden="true" />
          <span>Retry all failed ({totalRetryable})</span>
        </button>
      </section>

      {runError ? (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-xl border border-error/30 bg-error-container px-4 py-3 text-sm text-on-error-container"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{runError}</span>
        </div>
      ) : null}

      {/* Separate Progress Card per Selected Platform (1/3 width desktop, centered for 1 or 2) */}
      {activeRunType === "contest" && activePlatforms.length > 0 ? (
        <section aria-label="Platform fetch progress" className="cp-progress-grid">
          {activePlatforms.map((platform) => {
            const t = contestTasks[platform];
            const total = t?.total || 0;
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
                      : t?.contestName || "Not started"
                }
                retryableCount={retryable}
                retrying={isRunning}
                onRetry={() => onRetryContestPlatform(platform)}
              />
            );
          })}
        </section>
      ) : null}

      {activeRunType === "particular-date" || activeRunType === "date-range" ? (
        <section aria-label="Platform fetch progress" className="cp-progress-grid">
          {(() => {
            const t = activeRunType === "particular-date" ? dateTask : rangeTask;
            const running = activeRunType === "particular-date" ? dateRunning : rangeRunning;
            const onRetry = activeRunType === "particular-date" ? onRetryDate : onRetryRange;
            const total = t?.total || 0;
            const completed = t?.completed || 0;
            const blocked = t?.blockedCount || 0;
            const done = Math.max(0, completed - blocked);
            const remaining = Math.max(0, total - completed);
            return (
              <ProgressCard
                platform="Codeforces"
                title={t?.contestName || runLabel}
                status={t?.status || "IDLE"}
                doneCount={done}
                blockedCount={blocked}
                remainingCount={remaining}
                total={total}
                detail={running ? t?.currentStudent : t?.status === "FAILED" ? t?.errorMessage : t?.contestName}
                retryableCount={getRetryableCount(t)}
                retrying={running}
                onRetry={onRetry}
              />
            );
          })()}
        </section>
      ) : null}

      {activeRunType === "ranking" && rankingProgressEntries.length > 0 ? (
        <section aria-label="Platform fetch progress" className="cp-progress-grid">
          {rankingProgressEntries.map(([platform, p]) => (
            <ProgressCard
              key={platform}
              platform={platform}
              title={platform}
              status={p.status}
              doneCount={p.doneCount || 0}
              blockedCount={p.blockedCount || 0}
              remainingCount={p.remaining || 0}
              total={p.total || 0}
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
            />
          ))}
        </section>
      ) : null}

      {/* Full-Width Student Preview Table (real data from uploaded file) */}
      {previewStudents.length > 0 ? (
        <section className="flex flex-col gap-3">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
            <h2 className="font-title text-lg font-semibold text-ink">Student Preview</h2>
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center rounded-full border border-outline-variant bg-card px-3 py-1 text-xs font-semibold text-ink tabular-nums">
                Total: {previewStudents.length}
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
                {previewStudents.map((student) => {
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

          <p className="text-xs text-ink-muted tabular-nums">
            Showing {previewStudents.length} of {previewStudents.length} student
            {previewStudents.length === 1 ? "" : "s"}
            {preview?.filename ? ` from ${preview.filename}` : ""}
          </p>
        </section>
      ) : null}

      {/* Rate-Limit Info Card (Real Backend Pacing Settings) */}
      <section className="cp-card space-y-3">
        <div className="flex items-center gap-2">
          <Info className="h-4 w-4 text-primary" aria-hidden="true" />
          <h2 className="font-title text-sm font-semibold text-ink">Rate-Limit &amp; Polite Pacing Settings</h2>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
          {RATE_LIMIT_INFO.map((item) => (
            <div key={item.platform} className="cp-subpanel p-3.5 space-y-1.5">
              <PlatformBadge platform={item.platform} />
              <p className="font-mono text-xs font-semibold text-ink">{item.delay}</p>
              <p className="text-xs text-ink-muted">{item.detail}</p>
            </div>
          ))}
        </div>
      </section>

      {/* Footer Navigation */}
      <section className="flex flex-wrap items-center justify-between gap-3">
        <button type="button" onClick={onBackToPreview} className="cp-btn-secondary">
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
          <span>Back to Preview</span>
        </button>

        <div className="flex flex-wrap items-center gap-2.5">
          {activeRunType === "ranking" ? (
            <button
              type="button"
              disabled={!anyCompleted}
              onClick={onGoToRanking}
              className="cp-btn-primary"
            >
              <span>View Batch Ranking</span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          ) : (
            <button
              type="button"
              disabled={!anyCompleted}
              onClick={onGoToResults}
              className="cp-btn-primary"
            >
              <span>View Results Overview</span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          )}
        </div>
      </section>
    </motion.div>
  );
}
