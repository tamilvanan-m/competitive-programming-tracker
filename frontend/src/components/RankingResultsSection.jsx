import { useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  Code2,
  Download,
  Info,
  Play,
  RefreshCw,
  Search,
  TrendingUp,
} from "lucide-react";
import { getTodayIst, handleTabKeyDown, shiftDateStr } from "../constants";
import { PlatformBadge, PlatformDot, RankBadge, ScoreBar, StatusChip } from "./StatusChip";

const METRIC_TABS = [
  { id: "rating", label: "Rating", icon: TrendingUp },
  { id: "solved", label: "Problem Solved", icon: Code2 },
];

function isFailedCell(cellStatus, rawVal) {
  return (
    cellStatus === "BLOCKED" ||
    cellStatus === "TEMP_ERROR" ||
    cellStatus === "INVALID_USER" ||
    cellStatus === "INCOMPLETE" ||
    rawVal === "Error" ||
    rawVal === "Incomplete" ||
    rawVal === "Blocked" ||
    rawVal === "Temp error" ||
    rawVal === "Check username"
  );
}

function formatMaxRating(value) {
  const num = Number(value);
  if (!Number.isFinite(num) || num <= 0) return "0";
  return Math.round(num).toLocaleString("en-US");
}

function getFailedPlatforms(ranking) {
  if (!ranking || !Array.isArray(ranking.platforms)) return [];
  return ranking.platforms
    .map((platform) => ({
      platform,
      failed: Number(ranking.failedCountByPlatform?.[platform] || 0),
      retryable: Number(ranking.retryableCountByPlatform?.[platform] || 0),
    }))
    .filter((entry) => entry.failed > 0);
}

function getMaxSolvedByPlatform(ranking) {
  const map = {};
  if (!ranking || !Array.isArray(ranking.platforms)) return map;
  ranking.platforms.forEach((p) => {
    let max = 0;
    const rows = ranking.platformRows?.[p] || ranking.combinedRows || [];
    rows.forEach((row) => {
      const n = Number(row.rawDisplayByPlatform?.[p]);
      if (Number.isFinite(n) && row.cellStatusByPlatform?.[p] === "SUCCESS" && n > max) {
        max = n;
      }
    });
    map[p] = max;
  });
  return map;
}

function RankingPanelContent({
  panelTab,
  task,
  running,
  activeJobId,
  rankingPlatforms,
  rankingMetric,
  setRankingMetric,
  rankingStartDate,
  setRankingStartDate,
  rankingEndDate,
  setRankingEndDate,
  search,
  onSearchChange,
  onFetchTab,
}) {
  const isRatingTab = panelTab === "rating";
  const ranking = task?.ranking;
  const isCompleted = task?.status === "COMPLETED" && Boolean(ranking);
  const isRunning = running || task?.status === "RUNNING" || task?.status === "QUEUED";
  const isCfOnly = rankingPlatforms.length === 1 && rankingPlatforms[0] === "Codeforces";
  const todayIst = getTodayIst();
  const tempDeleted = !activeJobId;

  const rawRows = useMemo(() => {
    if (!isCompleted) return [];
    return ranking.combinedRows || [];
  }, [isCompleted, ranking]);

  const filteredRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return rawRows;
    return rawRows.filter((row) => {
      if (row.registerNumber?.toLowerCase().includes(q)) return true;
      if (row.studentName?.toLowerCase().includes(q)) return true;
      return Object.values(row.handles || {}).some((h) => h && String(h).toLowerCase().includes(q));
    });
  }, [rawRows, search]);

  const maxCombinedSolved = useMemo(() => {
    if (!isCompleted || isRatingTab) return 1;
    let max = 0;
    rawRows.forEach((row) => {
      if (row.hasError) return;
      const val = Number(row.scoreDisplay);
      if (Number.isFinite(val) && val > max) max = val;
    });
    return max || 1;
  }, [isCompleted, isRatingTab, rawRows]);

  const maxSolvedByPlatform = useMemo(
    () => (isCompleted && !isRatingTab ? getMaxSolvedByPlatform(ranking) : {}),
    [isCompleted, isRatingTab, ranking]
  );

  if (isRunning && !isCompleted) {
    const completed = task?.completed ?? 0;
    const total = task?.total ?? 0;
    const pct = total > 0 ? Math.min(100, Math.round((completed / total) * 100)) : 0;
    return (
      <div className="rounded-2xl border border-outline-variant bg-card p-6 shadow-card space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="font-title text-base font-semibold text-ink">
              Fetching {isRatingTab ? "Rating" : "Problem Solved"} Ranking…
            </h2>
            <p className="text-xs text-ink-muted mt-0.5">
              {task?.currentStep || "Querying selected platforms in parallel with rate-limit pacing."}
            </p>
          </div>
          <span className="font-mono text-xs font-semibold text-primary tabular-nums">
            {completed} / {total} ({pct}%)
          </span>
        </div>
        <div className="h-2 w-full overflow-hidden rounded-full bg-surface-high" aria-hidden="true">
          <div
            className="h-full rounded-full bg-primary transition-all duration-300"
            style={{ width: `${pct}%` }}
          />
        </div>
        {task?.platformProgress ? (
          <div className="flex flex-wrap gap-2">
            {Object.entries(task.platformProgress).map(([plat, p]) => (
              <span key={plat} className="cp-pill">
                <PlatformDot platform={plat} />
                <span>{plat}:</span>
                <strong className="font-mono text-ink tabular-nums">
                  {p.doneCount ?? 0}/{p.total ?? 0}
                </strong>
              </span>
            ))}
          </div>
        ) : null}
      </div>
    );
  }

  if (!isCompleted) {
    const targetSolvedMetric =
      isCfOnly && rankingMetric === "SOLVED_DATE_RANGE" ? "SOLVED_DATE_RANGE" : "SOLVED_ALL_TIME";
    const targetMetric = isRatingTab ? "RATING" : targetSolvedMetric;
    const canFetch =
      !tempDeleted &&
      rankingPlatforms.length > 0 &&
      (targetMetric !== "SOLVED_DATE_RANGE" ||
        (Boolean(rankingStartDate && rankingEndDate) && rankingEndDate >= rankingStartDate));

    return (
      <div className="rounded-2xl border border-outline-variant bg-card p-6 shadow-card space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1 max-w-xl">
            <h2 className="font-title text-base font-semibold text-ink">
              {isRatingTab ? "Rating ranking not fetched yet" : "Problem solved ranking not fetched yet"}
            </h2>
            <p className="text-xs text-ink-muted">
              {tempDeleted
                ? "The temporary workbook was deleted after export. Re-upload your .xlsx file in Upload & Setup to fetch this ranking view."
                : isRatingTab
                  ? "Fetch live ratings across the selected platforms to compute scaled /100 composite standings."
                  : "Fetch live solved problem counts across the selected platforms to rank total problems solved."}
            </p>
          </div>
          <button
            type="button"
            disabled={!canFetch || isRunning}
            onClick={() => onFetchTab(panelTab, targetMetric)}
            className="cp-btn-primary py-2 text-xs min-h-[40px] shrink-0"
          >
            <Play className="h-4 w-4" aria-hidden="true" />
            <span>{isRatingTab ? "Fetch Rating Ranking" : "Fetch Problem Solved"}</span>
          </button>
        </div>

        {!isRatingTab && isCfOnly && !tempDeleted ? (
          <div className="flex flex-wrap items-end gap-3 border-t border-outline-variant pt-3">
            <div className="flex items-center gap-1.5">
              {[
                { id: "SOLVED_ALL_TIME", label: "Problem Solved" },
                { id: "SOLVED_DATE_RANGE", label: "Date range solved" },
              ].map((opt) => {
                const active = targetSolvedMetric === opt.id;
                return (
                  <button
                    key={opt.id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => setRankingMetric(opt.id)}
                    className={`rounded-lg border px-2.5 py-1.5 text-xs font-semibold transition ${
                      active
                        ? "border-primary bg-primary text-on-primary"
                        : "border-outline-variant bg-surface-low text-ink-muted hover:border-primary hover:text-ink"
                    }`}
                  >
                    {opt.label}
                  </button>
                );
              })}
            </div>
            {targetSolvedMetric === "SOLVED_DATE_RANGE" ? (
              <div className="flex flex-wrap items-end gap-2">
                <div>
                  <label htmlFor="res-rank-start" className="mb-1 block text-[11px] font-medium text-ink-muted">
                    From (IST)
                  </label>
                  <input
                    id="res-rank-start"
                    type="date"
                    value={rankingStartDate}
                    max={todayIst}
                    onChange={(e) => setRankingStartDate(e.target.value)}
                    className="cp-input py-1.5 text-xs"
                  />
                </div>
                <div>
                  <label htmlFor="res-rank-end" className="mb-1 block text-[11px] font-medium text-ink-muted">
                    To (IST)
                  </label>
                  <input
                    id="res-rank-end"
                    type="date"
                    value={rankingEndDate}
                    max={todayIst}
                    onChange={(e) => setRankingEndDate(e.target.value)}
                    className="cp-input py-1.5 text-xs"
                  />
                </div>
                <button
                  type="button"
                  onClick={() => {
                    const end = getTodayIst();
                    setRankingStartDate(shiftDateStr(end, -29));
                    setRankingEndDate(end);
                  }}
                  className="rounded-lg border border-outline-variant bg-surface-low px-2.5 py-1.5 text-xs font-medium text-ink-muted hover:border-primary hover:text-primary"
                >
                  Last 30d
                </button>
              </div>
            ) : null}
          </div>
        ) : null}
      </div>
    );
  }

  const platforms = ranking.platforms || [];
  const incompleteRowCount = rawRows.filter((r) => r.hasError).length;

  return (
    <div className="space-y-4">
      {/* Toolbar: Group max pills + Search */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          {isRatingTab ? (
            platforms.map((p) => (
              <span key={p} className="cp-pill">
                <PlatformDot platform={p} />
                <span>{p} max rating:</span>
                <strong className="font-mono text-ink tabular-nums">
                  {formatMaxRating(ranking.maxRatingByPlatform?.[p])}
                </strong>
              </span>
            ))
          ) : (
            <>
              <span className="cp-pill">{ranking.metricLabel || "Problem Solved"}</span>
              {platforms.map((p) => (
                <span key={p} className="cp-pill">
                  <PlatformDot platform={p} />
                  <span>{p} max solved:</span>
                  <strong className="font-mono text-ink tabular-nums">{maxSolvedByPlatform[p] ?? 0}</strong>
                </span>
              ))}
            </>
          )}
          {incompleteRowCount > 0 ? (
            <span className="inline-flex items-center gap-1 rounded-full bg-warning-container px-3 py-1 text-xs font-semibold text-on-warning-container">
              Incomplete: <span className="font-mono tabular-nums">{incompleteRowCount}</span>
            </span>
          ) : null}
        </div>

        <div className="relative w-full max-w-xs">
          <Search
            className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-ink-subtle"
            aria-hidden="true"
          />
          <input
            type="search"
            value={search}
            onChange={(e) => onSearchChange(e.target.value)}
            placeholder="Search student, reg. no, or handle..."
            aria-label={`Search ${isRatingTab ? "rating" : "problems solved"} ranking`}
            className="cp-input w-full py-1.5 !pl-9 text-xs"
          />
        </div>
      </div>

      {/* Table Card */}
      <div
        data-component-id="table-interactive"
        data-component-type="table"
        data-component-variant="interactive"
        className="w-full overflow-x-auto rounded-2xl border border-outline-variant bg-card shadow-card"
      >
        <table className="w-full border-collapse text-left text-sm">
          <thead className="border-b border-outline-variant bg-surface-low">
            <tr>
              <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap w-24">
                Rank
              </th>
              <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                Reg. No
              </th>
              <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                Student Name
              </th>
              {platforms.map((platform) => (
                <th key={platform} scope="col" className="px-4 py-3 whitespace-nowrap">
                  <PlatformBadge platform={platform} />
                </th>
              ))}
              <th
                scope="col"
                aria-sort="descending"
                className="px-4 py-3 text-xs font-semibold text-primary whitespace-nowrap"
              >
                {isRatingTab ? "Combined Score /100" : "Total Solved"}
              </th>
              <th scope="col" className="px-4 py-3 text-xs font-semibold text-ink-muted whitespace-nowrap">
                Notes
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-outline-variant/60">
            {filteredRows.length === 0 ? (
              <tr>
                <td
                  colSpan={5 + platforms.length}
                  className="px-4 py-10 text-center text-sm text-ink-muted"
                >
                  {rawRows.length === 0
                    ? "No students found in the uploaded sheet."
                    : `No students match “${search}”.`}
                </td>
              </tr>
            ) : (
              filteredRows.map((row) => {
                const combinedNumeric = Number(row.scoreDisplay);
                return (
                  <tr
                    key={row.registerNumber}
                    className={
                      row.hasError ? "bg-warning-container/25" : "transition-colors hover:bg-surface-low/60"
                    }
                  >
                    <td className="px-4 py-3 whitespace-nowrap">
                      <RankBadge rankDisplay={row.rankDisplay} hasError={row.hasError} />
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      <code className="rounded-md border border-outline-variant bg-surface-low px-2 py-0.5 font-mono text-xs text-ink tabular-nums">
                        {row.registerNumber}
                      </code>
                    </td>
                    <td className="px-4 py-3 font-medium text-ink whitespace-nowrap">{row.studentName}</td>

                    {platforms.map((platform) => {
                      const rawVal = String(row.rawDisplayByPlatform?.[platform] ?? "");
                      const cellStatus = row.cellStatusByPlatform?.[platform];
                      const hint = row.hintByPlatform?.[platform] || "";
                      const hasScaled =
                        row.scaledByPlatform && Object.prototype.hasOwnProperty.call(row.scaledByPlatform, platform);
                      const failed = isFailedCell(cellStatus, rawVal);

                      if (failed) {
                        return (
                          <td key={platform} className="px-4 py-3 whitespace-nowrap" title={hint || rawVal || undefined}>
                            <StatusChip value="Incomplete" statusType="INCOMPLETE" />
                          </td>
                        );
                      }

                      if (isRatingTab) {
                        const isUnrated =
                          rawVal === "No rating" ||
                          rawVal === "No rating (0)" ||
                          rawVal === "Not in sheet" ||
                          rawVal === "Not in sheet (0)" ||
                          rawVal === "";
                        if (isUnrated) {
                          return (
                            <td key={platform} className="px-4 py-3 whitespace-nowrap" title={hint || undefined}>
                              <StatusChip value={rawVal || "No rating"} />
                            </td>
                          );
                        }
                        return (
                          <td key={platform} className="px-4 py-3 whitespace-nowrap">
                            <div className="flex items-baseline gap-2 font-mono tabular-nums">
                              <span className="text-sm font-semibold text-ink">{rawVal}</span>
                              {hasScaled ? (
                                <span className="text-xs text-ink-subtle">
                                  ({Number(row.scaledByPlatform[platform]).toFixed(1)})
                                </span>
                              ) : null}
                            </div>
                          </td>
                        );
                      }

                      const isMissingSheet = rawVal === "Not in sheet" || rawVal === "Not in sheet (0)" || rawVal === "";
                      if (isMissingSheet) {
                        return (
                          <td key={platform} className="px-4 py-3 whitespace-nowrap" title={hint || undefined}>
                            <StatusChip value={rawVal || "Not in sheet"} />
                          </td>
                        );
                      }

                      return (
                        <td key={platform} className="px-4 py-3 whitespace-nowrap">
                          <span className="font-mono text-sm font-semibold text-ink tabular-nums">{rawVal}</span>
                        </td>
                      );
                    })}

                    <td className="px-4 py-3 whitespace-nowrap">
                      {!row.hasError && Number.isFinite(combinedNumeric) ? (
                        <div className="flex items-center gap-3">
                          <span className="w-12 font-mono text-sm font-bold text-primary tabular-nums">
                            {isRatingTab ? combinedNumeric.toFixed(1) : row.scoreDisplay}
                          </span>
                          <ScoreBar
                            value={combinedNumeric}
                            max={isRatingTab ? 100 : maxCombinedSolved}
                            colorClass="bg-primary"
                          />
                        </div>
                      ) : (
                        <StatusChip value="Incomplete" statusType="INCOMPLETE" />
                      )}
                    </td>

                    <td className="px-4 py-3 text-xs text-ink-muted max-w-[260px] truncate" title={row.notes || undefined}>
                      {row.notes && row.notes !== "OK" ? row.notes : ""}
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      {/* Scoring note */}
      <div className="flex items-start gap-2 rounded-xl border border-outline-variant bg-surface-low px-4 py-3 text-xs text-ink-muted">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
        <p>
          {isRatingTab ? (
            <>
              <strong className="text-ink">Scoring note:</strong> Each platform rating is scaled to 100 using the
              group&apos;s maximum rating (
              {platforms.map((p, i) => (
                <span key={p}>
                  {i > 0 ? ", " : ""}
                  <strong className="text-ink">{p}</strong>: {formatMaxRating(ranking.maxRatingByPlatform?.[p])}
                </span>
              ))}
              ) via <code className="font-mono text-[11px] text-ink">(rating / maxRating) × 100</code>, then averaged
              across the {platforms.length} selected platform{platforms.length === 1 ? "" : "s"}. Unrated or missing
              handles count as 0. Students with failed fetches are shown as{" "}
              <strong className="text-ink">Incomplete</strong> (never 0).
            </>
          ) : (
            <>
              <strong className="text-ink">Scoring note:</strong> Total problems solved sums unique accepted problems
              across the {platforms.length} selected platform{platforms.length === 1 ? "" : "s"} (
              {ranking.metricLabel || "Problem Solved"}). Missing sheet entries count as 0. Students with failed
              fetches are shown as <strong className="text-ink">Incomplete</strong> (never 0).
            </>
          )}
        </p>
      </div>
    </div>
  );
}

export function RankingResultsSection({
  activeJobId,
  rankingPlatforms,
  rankingMetric,
  setRankingMetric,
  rankingStartDate,
  setRankingStartDate,
  rankingEndDate,
  setRankingEndDate,
  rankingTasksByTab,
  activeRankingTab,
  onSelectRankingTab,
  rankingRunning,
  rankingDownloading,
  downloadedTaskIds,
  error,
  onFetchRankingTab,
  onRetryRankingAndGoToProgress,
  onDownloadRanking,
  onBackToProgress,
}) {
  const [search, setSearch] = useState("");

  const ratingTask = rankingTasksByTab?.rating || null;
  const solvedTask = rankingTasksByTab?.solved || null;
  const activeTask = activeRankingTab === "rating" ? ratingTask : solvedTask;
  const activeRanking = activeTask?.status === "COMPLETED" ? activeTask.ranking : null;

  const tempDeleted = !activeJobId;
  const activeDownloaded = Boolean(activeTask?.taskId && downloadedTaskIds?.[activeTask.taskId]);
  const canDownload = Boolean(activeRanking) && !rankingRunning && !tempDeleted && !activeDownloaded && !rankingDownloading;

  const failedPlatforms = useMemo(() => getFailedPlatforms(activeRanking), [activeRanking]);
  const retryableCount = Number(activeRanking?.totalRetryableCount ?? 0);

  const displayPlatforms = useMemo(() => {
    if (activeRanking && Array.isArray(activeRanking.platforms) && activeRanking.platforms.length > 0) {
      return activeRanking.platforms;
    }
    return rankingPlatforms;
  }, [activeRanking, rankingPlatforms]);

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col gap-6"
    >
      {/* Page Header */}
      <section className="flex flex-col md:flex-row md:items-end justify-between gap-4">
        <div>
          <h1 className="font-headline text-2xl sm:text-[28px] font-bold tracking-tight text-ink">
            Batch Ranking
          </h1>
          <p className="mt-1 text-sm text-ink-muted">
            Compare student standings by composite rating or total problems solved across platforms.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5 shrink-0">
          <button
            id="download-excel-btn"
            type="button"
            disabled={!canDownload}
            onClick={() => onDownloadRanking(activeRankingTab)}
            className="cp-btn-primary py-2 text-xs min-h-[40px]"
          >
            <Download className="h-4 w-4" aria-hidden="true" />
            <span>
              {rankingDownloading
                ? "Preparing .xlsx..."
                : activeDownloaded
                  ? "Downloaded & Deleted"
                  : "Download Excel"}
            </span>
          </button>
        </div>
      </section>

      {error ? (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-xl border border-error/30 bg-error-container px-4 py-3 text-sm text-on-error-container"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      ) : null}

      {activeDownloaded ? (
        <div className="flex items-start gap-2.5 rounded-xl border border-success/30 bg-success-container px-4 py-3 text-sm text-on-success-container">
          <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>
            Ranking workbook downloaded and temporary upload folder deleted from the server. Re-upload your{" "}
            <code className="font-mono text-xs">.xlsx</code> to run another ranking check.
          </span>
        </div>
      ) : null}

      {/* Partial Warning Banner — shown ONLY when some platform still has failed students */}
      {failedPlatforms.length > 0 ? (
        <div
          role="region"
          aria-label="Partial warning banner"
          data-component-id="banner-with-action"
          data-component-type="banner"
          data-component-variant="with-action"
          className="w-full rounded-xl border border-warning/30 bg-warning-container p-4 text-on-warning-container flex flex-col sm:flex-row sm:items-center justify-between gap-4"
        >
          <div className="flex items-start gap-3">
            <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0" aria-hidden="true" />
            <div>
              <h2 className="font-title text-sm sm:text-base font-semibold text-on-warning-container">
                Partial Warning: Incomplete Platform Data
              </h2>
              <p className="mt-0.5 text-xs sm:text-sm text-on-warning-container">
                {failedPlatforms.map((entry, idx) => (
                  <span key={entry.platform}>
                    {idx > 0 ? ", " : ""}
                    <strong>{entry.platform}</strong>: {entry.failed} failed student{entry.failed === 1 ? "" : "s"}
                    {entry.retryable > 0 ? ` (${entry.retryable} retryable)` : ""}
                  </span>
                ))}
                . Rankings reflect available scores only; failed students are marked Incomplete (never 0).
              </p>
            </div>
          </div>
          <button
            type="button"
            disabled={rankingRunning || (retryableCount > 0 && tempDeleted)}
            onClick={() =>
              retryableCount > 0 && !tempDeleted
                ? onRetryRankingAndGoToProgress(activeRankingTab)
                : onBackToProgress()
            }
            className="shrink-0 inline-flex items-center justify-center gap-1.5 rounded-lg border border-warning/40 bg-card px-3.5 py-2 text-xs font-semibold text-on-warning-container transition-colors hover:bg-surface-low disabled:cursor-not-allowed disabled:opacity-50"
          >
            {retryableCount > 0 && !tempDeleted ? (
              <>
                <RefreshCw className={`h-3.5 w-3.5 ${rankingRunning ? "animate-spin" : ""}`} aria-hidden="true" />
                <span>Retry Failed ({retryableCount})</span>
              </>
            ) : (
              <span>Go to Fetch Progress</span>
            )}
          </button>
        </div>
      ) : null}

      {/* Tabs: Rating | Problems Solved */}
      <div
        data-component-id="tabs-with-icon"
        data-component-type="tabs"
        data-component-variant="with-icon"
        className="w-full flex flex-col gap-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div
            role="tablist"
            aria-label="Ranking metric"
            className="inline-flex self-start rounded-xl border border-outline-variant bg-surface-container p-1 gap-1"
          >
            {METRIC_TABS.map((tab) => {
              const Icon = tab.icon;
              const selected = activeRankingTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  id={tab.id === "rating" ? "tab-rating" : "tab-solved"}
                  data-tab-id={tab.id}
                  aria-selected={selected}
                  aria-controls={tab.id === "rating" ? "panel-rating" : "panel-solved"}
                  tabIndex={selected ? 0 : -1}
                  onClick={() => onSelectRankingTab(tab.id)}
                  onKeyDown={(e) => handleTabKeyDown(e, METRIC_TABS, activeRankingTab, onSelectRankingTab)}
                  className={`rank-tab inline-flex items-center gap-2 rounded-lg px-4 py-2 text-sm font-semibold transition-colors cursor-pointer focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary ${
                    selected
                      ? "bg-card text-primary shadow-sm"
                      : "text-ink-muted hover:text-ink"
                  }`}
                >
                  <Icon className="h-4 w-4" aria-hidden="true" />
                  <span>{tab.label}</span>
                </button>
              );
            })}
          </div>

          {displayPlatforms.length > 0 ? (
            <div className="flex flex-wrap items-center gap-2" aria-label="Included platforms">
              {displayPlatforms.map((platform) => (
                <PlatformBadge key={platform} platform={platform} />
              ))}
            </div>
          ) : null}
        </div>

        {/* Panel 1: Rating Leaderboard */}
        <div
          role="tabpanel"
          id="panel-rating"
          aria-labelledby="tab-rating"
          tabIndex={0}
          hidden={activeRankingTab !== "rating"}
          className="w-full"
        >
          <RankingPanelContent
            panelTab="rating"
            task={ratingTask}
            running={rankingRunning && activeRankingTab === "rating"}
            activeJobId={activeJobId}
            rankingPlatforms={rankingPlatforms}
            rankingMetric={rankingMetric}
            setRankingMetric={setRankingMetric}
            rankingStartDate={rankingStartDate}
            setRankingStartDate={setRankingStartDate}
            rankingEndDate={rankingEndDate}
            setRankingEndDate={setRankingEndDate}
            search={search}
            onSearchChange={setSearch}
            onFetchTab={onFetchRankingTab}
          />
        </div>

        {/* Panel 2: Problems Solved Leaderboard */}
        <div
          role="tabpanel"
          id="panel-solved"
          aria-labelledby="tab-solved"
          tabIndex={0}
          hidden={activeRankingTab !== "solved"}
          className="w-full"
        >
          <RankingPanelContent
            panelTab="solved"
            task={solvedTask}
            running={rankingRunning && activeRankingTab === "solved"}
            activeJobId={activeJobId}
            rankingPlatforms={rankingPlatforms}
            rankingMetric={rankingMetric}
            setRankingMetric={setRankingMetric}
            rankingStartDate={rankingStartDate}
            setRankingStartDate={setRankingStartDate}
            rankingEndDate={rankingEndDate}
            setRankingEndDate={setRankingEndDate}
            search={search}
            onSearchChange={setSearch}
            onFetchTab={onFetchRankingTab}
          />
        </div>
      </div>

      {/* Footer Nav */}
      <section className="flex flex-wrap items-center justify-between gap-3">
        <button type="button" onClick={onBackToProgress} className="cp-btn-secondary">
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
          <span>Back to Preview &amp; Fetch Progress</span>
        </button>
      </section>
    </motion.div>
  );
}
