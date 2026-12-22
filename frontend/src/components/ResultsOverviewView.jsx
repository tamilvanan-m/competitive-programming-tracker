import { useEffect, useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  Download,
  RefreshCw,
  Search,
  Trash2,
} from "lucide-react";
import { exportRowsToCsv } from "../api";
import { classifyRowFilter, formatDdMmYyyy, getContestSelectionKey, getRetryableCount, handleTabKeyDown } from "../constants";
import { RankingResultsSection } from "./RankingResultsSection";
import { PlatformBadge, PlatformDot, ScoreBar, StatusChip } from "./StatusChip";

const FILTER_CHIPS = [
  { id: "all", label: "All" },
  { id: "success", label: "Success" },
  { id: "blocked", label: "Blocked" },
  { id: "check", label: "Check username" },
  { id: "incomplete", label: "Incomplete" },
];

export function ResultsOverviewView({
  resultsMode, // "contest" | "particular-date" | "date-range" | "ranking"
  preview,
  activeJobId,
  activePlatforms,
  contestTasks,
  contestRunningByPlatform,
  contestDownloadingByPlatform,
  allDownloading = false,
  checkingDuplicates = false,
  duplicatePrompt = null,
  downloadNotice = "",
  dateTask,
  dateRunning,
  dateDownloading,
  rangeTask,
  rangeRunning,
  rangeDownloading,
  rankingPlatforms = [],
  rankingMetric,
  setRankingMetric,
  rankingStartDate,
  setRankingStartDate,
  rankingEndDate,
  setRankingEndDate,
  rankingTasksByTab,
  activeRankingTab = "rating",
  onSelectRankingTab,
  rankingRunning = false,
  rankingDownloading = false,
  onFetchRankingTab,
  onRetryRankingAndGoToProgress,
  onDownloadRanking,
  downloadedTaskIds,
  error,
  onRetryContestPlatform,
  onRetryDate,
  onRetryRange,
  onDownloadContestPlatform,
  onDownloadAllContestPlatforms,
  onConfirmDuplicateDownload,
  onCancelDuplicatePrompt,
  onDownloadDate,
  onDownloadRange,
  onBackToProgress,
  onClearSession,
}) {
  const [filter, setFilter] = useState("all");
  const [search, setSearch] = useState("");
  const [activeTab, setActiveTab] = useState("");
  const [selectedContestKeyByPlatform, setSelectedContestKeyByPlatform] = useState({});

  const isContest = resultsMode === "contest";
  const tempDeleted = !activeJobId;

  const platformsWithResults = useMemo(() => {
    if (!isContest) return [];
    return activePlatforms.filter(
      (p) => contestTasks[p]?.status === "COMPLETED" && Array.isArray(contestTasks[p]?.results)
    );
  }, [isContest, activePlatforms, contestTasks]);

  const tabItems = useMemo(() => {
    if (!isContest || platformsWithResults.length === 0) return [];
    return platformsWithResults.map((p) => ({ id: p, label: p }));
  }, [isContest, platformsWithResults]);

  useEffect(() => {
    if (!isContest || tabItems.length === 0) return;
    if (!tabItems.some((t) => t.id === activeTab)) {
      setActiveTab(tabItems[0].id);
    }
  }, [isContest, tabItems, activeTab]);

  const activePlatformTask = isContest && activeTab ? contestTasks[activeTab] : null;
  const activeContests = useMemo(() => {
    if (!isContest || !activePlatformTask) return [];
    if (Array.isArray(activePlatformTask.contests) && activePlatformTask.contests.length > 0) {
      return activePlatformTask.contests;
    }
    return [
      {
        platform: activeTab,
        contestCode: String(activePlatformTask.contestId || ""),
        contestTitle: activePlatformTask.contestName || "Contest",
        contestDate: activePlatformTask.contestDate || "",
        startIst: "",
      },
    ];
  }, [isContest, activePlatformTask, activeTab]);

  const activeContestKey = useMemo(() => {
    if (!isContest || activeContests.length === 0) return "";
    const chosen = selectedContestKeyByPlatform[activeTab];
    if (chosen && activeContests.some((c) => getContestSelectionKey(c) === chosen)) {
      return chosen;
    }
    return getContestSelectionKey(activeContests[0]);
  }, [isContest, activeContests, selectedContestKeyByPlatform, activeTab]);

  const singleTask = useMemo(() => {
    if (resultsMode === "particular-date") return dateTask;
    if (resultsMode === "date-range") return rangeTask;
    if (isContest && activeTab) return contestTasks[activeTab];
    return null;
  }, [resultsMode, isContest, activeTab, dateTask, rangeTask, contestTasks]);

  const singleRows = useMemo(() => {
    if (!singleTask) return [];
    if (isContest && singleTask.resultsByContest && activeContestKey) {
      const keyed = singleTask.resultsByContest[activeContestKey];
      if (Array.isArray(keyed)) return keyed;
    }
    return singleTask.results || [];
  }, [isContest, singleTask, activeContestKey]);

  const filterCounts = useMemo(() => {
    const counts = { all: 0, success: 0, blocked: 0, check: 0, incomplete: 0 };
    singleRows.forEach((r) => {
      counts.all += 1;
      counts[classifyRowFilter(r)] += 1;
    });
    return counts;
  }, [singleRows]);

  const filteredSingleRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    return singleRows.filter((row) => {
      if (filter !== "all" && classifyRowFilter(row) !== filter) return false;
      if (!q) return true;
      return (
        row.registerNumber?.toLowerCase().includes(q) ||
        row.studentName?.toLowerCase().includes(q) ||
        row.handle?.toLowerCase().includes(q)
      );
    });
  }, [singleRows, filter, search]);

  const maxSolved = useMemo(() => {
    let m = 0;
    singleRows.forEach((r) => {
      if (r.statusType === "SUCCESS") {
        const n = Number(r.problemsSolved);
        if (Number.isFinite(n) && n > m) m = n;
      }
    });
    return m || 1;
  }, [singleRows]);

  const singleRetryable = getRetryableCount(singleTask);
  const singleRunning =
    resultsMode === "particular-date"
      ? dateRunning
      : resultsMode === "date-range"
        ? rangeRunning
        : isContest && activeTab
          ? Boolean(contestRunningByPlatform[activeTab])
          : false;
  const singleDownloading =
    resultsMode === "particular-date"
      ? dateDownloading
      : resultsMode === "date-range"
        ? rangeDownloading
        : isContest && activeTab
          ? Boolean(contestDownloadingByPlatform[activeTab])
          : false;
  const anyDownloading =
    allDownloading ||
    checkingDuplicates ||
    dateDownloading ||
    rangeDownloading ||
    rankingDownloading ||
    Object.values(contestDownloadingByPlatform).some(Boolean);
  const singleDownloaded = Boolean(singleTask?.taskId && downloadedTaskIds[singleTask.taskId]);
  const anyPlatformRunning = isContest && platformsWithResults.some((p) => Boolean(contestRunningByPlatform[p]));
  const allPlatformsDownloaded =
    isContest &&
    platformsWithResults.length > 0 &&
    platformsWithResults.every((p) => Boolean(downloadedTaskIds[contestTasks[p]?.taskId]));

  function handlePrimaryDownload() {
    if (resultsMode === "particular-date") onDownloadDate();
    else if (resultsMode === "date-range") onDownloadRange();
    else if (isContest && platformsWithResults.length > 1) onDownloadAllContestPlatforms();
    else if (isContest && activeTab) onDownloadContestPlatform(activeTab);
  }

  function handleExportCsvFallback() {
    const label = (isContest ? activeTab || "results" : resultsMode || "results").toLowerCase();
    const headers = isContest
      ? ["Register Number", "Student Name", "Username", "Attended", "Problems Solved", "Status", "Note"]
      : ["Register Number", "Student Name", "Username", "Problems Solved", "Status", "Note"];
    const csvRows = (singleRows || []).map((r) =>
      isContest
        ? [r.registerNumber, r.studentName, r.handle || "", r.attended || "", r.problemsSolved || "", r.statusType || "", r.note || ""]
        : [r.registerNumber, r.studentName, r.handle || "", r.problemsSolved || "", r.statusType || "", r.note || ""]
    );
    exportRowsToCsv(headers, csvRows, `cp_tracker_${label}_results.csv`);
  }

  function handleSingleRetry() {
    if (resultsMode === "particular-date") onRetryDate();
    else if (resultsMode === "date-range") onRetryRange();
    else if (isContest && activeTab) onRetryContestPlatform(activeTab);
  }

  const anyDownloaded =
    singleDownloaded ||
    (isContest && platformsWithResults.some((p) => Boolean(downloadedTaskIds[contestTasks[p]?.taskId])));

  if (resultsMode === "ranking") {
    return (
      <RankingResultsSection
        activeJobId={activeJobId}
        rankingPlatforms={rankingPlatforms}
        rankingMetric={rankingMetric}
        setRankingMetric={setRankingMetric}
        rankingStartDate={rankingStartDate}
        setRankingStartDate={setRankingStartDate}
        rankingEndDate={rankingEndDate}
        setRankingEndDate={setRankingEndDate}
        rankingTasksByTab={rankingTasksByTab}
        activeRankingTab={activeRankingTab}
        onSelectRankingTab={onSelectRankingTab}
        rankingRunning={rankingRunning}
        rankingDownloading={rankingDownloading}
        downloadedTaskIds={downloadedTaskIds}
        error={error}
        onFetchRankingTab={onFetchRankingTab}
        onRetryRankingAndGoToProgress={onRetryRankingAndGoToProgress}
        onDownloadRanking={onDownloadRanking}
        onBackToProgress={onBackToProgress}
      />
    );
  }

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
            Results Overview
          </h1>
          <p className="mt-1 text-sm text-ink-muted">
            {isContest
              ? "Review attendance and problems solved, filter by real status, and export updated Excel sheets."
              : `${singleTask?.contestName || "Solved count"} (IST) — failed or incomplete cells are never displayed as 0.`}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <button
            type="button"
            disabled={singleRunning || tempDeleted || singleRetryable === 0}
            onClick={handleSingleRetry}
            className="cp-btn-secondary py-2 text-xs"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${singleRunning ? "animate-spin" : ""}`} aria-hidden="true" />
            <span>Retry Failed ({singleRetryable})</span>
          </button>
          <button
            id="download-excel-btn"
            type="button"
            disabled={
              tempDeleted ||
              anyDownloading ||
              (isContest && platformsWithResults.length > 1 ? anyPlatformRunning : singleRunning)
            }
            onClick={handlePrimaryDownload}
            className="cp-btn-primary py-2 text-xs min-h-[40px]"
          >
            <Download className="h-4 w-4" aria-hidden="true" />
            <span>
              {checkingDuplicates
                ? "Checking headers..."
                : isContest && platformsWithResults.length > 1
                  ? allDownloading
                    ? "Preparing file..."
                    : allPlatformsDownloaded
                      ? "Download All Again"
                      : "Download All Platforms .xlsx"
                  : singleDownloading
                    ? "Preparing file..."
                    : singleDownloaded
                      ? "Download Again"
                      : isContest
                        ? `Download ${activeTab || "Platform"} .xlsx`
                        : "Download Updated .xlsx"}
            </span>
          </button>
        </div>
      </section>

      {duplicatePrompt ? (
        <div
          role="alertdialog"
          aria-labelledby="dup-prompt-title"
          className="rounded-2xl border border-warning/40 bg-warning-container p-4 text-on-warning-container space-y-3"
        >
          <div className="flex items-start gap-2.5">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <div className="space-y-1 min-w-0">
              <h2 id="dup-prompt-title" className="text-sm font-semibold">
                Duplicate column header(s) already exist in your Excel file
              </h2>
              <p className="text-xs opacity-90">
                Choose whether to skip the existing contest column(s) (default) or overwrite them with this run&apos;s results.
              </p>
              <ul className="mt-1 list-disc pl-5 text-xs font-mono space-y-0.5">
                {duplicatePrompt.duplicates.map((d, i) => (
                  <li key={`${d.platform}-${d.contestKey}-${i}`}>
                    {d.platform}: {d.attendedHeader}
                  </li>
                ))}
              </ul>
            </div>
          </div>
          <div className="flex flex-wrap items-center justify-end gap-2">
            <button
              type="button"
              onClick={onCancelDuplicatePrompt}
              className="rounded-lg border border-outline-variant bg-card px-3 py-1.5 text-xs font-semibold text-ink hover:bg-surface-low"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={() => onConfirmDuplicateDownload("overwrite")}
              className="rounded-lg border border-warning/60 bg-card px-3 py-1.5 text-xs font-semibold text-on-warning-container hover:bg-surface-low"
            >
              Overwrite existing &amp; Download
            </button>
            <button
              type="button"
              onClick={() => onConfirmDuplicateDownload("skip")}
              className="cp-btn-primary py-1.5 px-3 text-xs"
            >
              Skip existing &amp; Download
            </button>
          </div>
        </div>
      ) : null}

      {downloadNotice ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-info/30 bg-info-container px-4 py-3 text-xs sm:text-sm text-on-info-container"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{downloadNotice}</span>
        </div>
      ) : null}

      {error ? (
        <div
          role="alert"
          className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 rounded-xl border border-error/30 bg-error-container px-4 py-3 text-sm text-on-error-container"
        >
          <div className="flex items-start gap-2.5 min-w-0">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span className="break-words">{error}</span>
          </div>
          <div className="flex flex-wrap items-center gap-2 shrink-0">
            {!tempDeleted ? (
              <button
                type="button"
                onClick={handlePrimaryDownload}
                className="rounded-lg border border-error/40 bg-card px-2.5 py-1 text-xs font-semibold text-on-error-container hover:bg-surface-low"
              >
                Retry
              </button>
            ) : null}
            {singleRows && singleRows.length > 0 ? (
              <button
                type="button"
                onClick={handleExportCsvFallback}
                className="rounded-lg border border-outline-variant bg-card px-2.5 py-1 text-xs font-semibold text-ink hover:bg-surface-low"
              >
                Export CSV backup
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {anyDownloaded ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-success/30 bg-success-container px-4 py-3 text-sm text-on-success-container">
          <div className="flex items-start gap-2.5 min-w-0">
            <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>
              Workbook downloaded. Your uploaded file stays available for up to 2 hours after last activity so you can
              download again or grab other platforms.
            </span>
          </div>
          {onClearSession && activeJobId ? (
            <button
              type="button"
              onClick={onClearSession}
              className="inline-flex items-center gap-1.5 rounded-lg border border-success/40 bg-card px-2.5 py-1 text-xs font-semibold text-ink hover:bg-surface-low shrink-0"
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Delete my data now</span>
            </button>
          ) : null}
        </div>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-outline-variant bg-surface-low px-4 py-2.5 text-xs text-ink-muted">
          <div className="flex items-center gap-2 min-w-0">
            <AlertTriangle className="h-3.5 w-3.5 shrink-0 text-warning" aria-hidden="true" />
            <span>
              Downloads append results into the first empty columns and can be repeated for up to 2 hours after your last
              activity before auto-deletion.
            </span>
          </div>
          {onClearSession && activeJobId ? (
            <button
              type="button"
              onClick={onClearSession}
              className="inline-flex items-center gap-1 rounded-lg border border-outline-variant bg-card px-2.5 py-1 text-xs font-semibold text-ink hover:bg-surface-high shrink-0"
            >
              <Trash2 className="h-3 w-3" aria-hidden="true" />
              <span>Delete my data now</span>
            </button>
          ) : null}
        </div>
      )}

      {/* Per-Platform Contest KPI Cards + Download Buttons */}
      {isContest && platformsWithResults.length > 0 ? (
        <section
          className={`grid grid-cols-1 gap-4 ${
            platformsWithResults.length === 2
              ? "md:grid-cols-2"
              : platformsWithResults.length >= 3
                ? "md:grid-cols-3"
                : ""
          }`}
        >
          {platformsWithResults.map((platform) => {
            const t = contestTasks[platform];
            const contests = Array.isArray(t.contests) && t.contests.length > 0 ? t.contests : [];
            const allContestRows =
              t.resultsByContest && Object.keys(t.resultsByContest).length > 0
                ? Object.values(t.resultsByContest).flat()
                : t.results || [];
            const yesCount = allContestRows.filter((r) => r.attended === "Yes").length;
            const solvedTotal = allContestRows.reduce((sum, r) => {
              const n = Number(r.problemsSolved);
              return Number.isFinite(n) && r.statusType === "SUCCESS" ? sum + n : sum;
            }, 0);
            const flagged = allContestRows.filter((r) => r.statusType && r.statusType !== "SUCCESS").length;
            const dl = Boolean(downloadedTaskIds[t.taskId]);
            const dling = Boolean(contestDownloadingByPlatform[platform]);

            return (
              <div key={platform} className="cp-card p-5 space-y-3">
                <div className="flex items-center justify-between gap-2">
                  <PlatformBadge platform={platform} />
                  <span className="font-mono text-[11px] font-semibold text-ink-subtle tabular-nums shrink-0">
                    {contests.length > 0 ? `${contests.length} contest(s)` : t.contestName}
                  </span>
                </div>
                <div className="grid grid-cols-3 gap-2 text-center">
                  <div className="cp-subpanel py-2">
                    <div className="font-mono text-base font-bold text-primary tabular-nums">
                      {yesCount}/{allContestRows.length}
                    </div>
                    <div className="text-[10px] font-semibold uppercase tracking-wide text-ink-subtle">Attended</div>
                  </div>
                  <div className="cp-subpanel py-2">
                    <div className="font-mono text-base font-bold text-ink tabular-nums">{solvedTotal}</div>
                    <div className="text-[10px] font-semibold uppercase tracking-wide text-ink-subtle">Solved</div>
                  </div>
                  <div className="cp-subpanel py-2">
                    <div
                      className={`font-mono text-base font-bold tabular-nums ${
                        flagged > 0 ? "text-warning" : "text-ink"
                      }`}
                    >
                      {flagged}
                    </div>
                    <div className="text-[10px] font-semibold uppercase tracking-wide text-ink-subtle">Flagged</div>
                  </div>
                </div>
                <button
                  type="button"
                  disabled={tempDeleted || anyDownloading || Boolean(contestRunningByPlatform[platform])}
                  onClick={() => onDownloadContestPlatform(platform)}
                  className="cp-btn-secondary w-full py-1.5 text-xs"
                >
                  <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>{dling ? "Preparing file..." : dl ? `Download ${platform} Again` : `Download ${platform} .xlsx`}</span>
                </button>
              </div>
            );
          })}
        </section>
      ) : null}

      {/* Table Card */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          {isContest && tabItems.length > 0 ? (
            <div
              role="tablist"
              aria-label="Contest result platforms"
              className="inline-flex flex-wrap gap-1 rounded-xl border border-outline-variant bg-surface-low p-1"
            >
              {tabItems.map((tab) => {
                const selected = activeTab === tab.id;
                return (
                  <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    data-tab-id={tab.id}
                    aria-selected={selected}
                    tabIndex={selected ? 0 : -1}
                    onClick={() => setActiveTab(tab.id)}
                    onKeyDown={(e) => handleTabKeyDown(e, tabItems, activeTab, setActiveTab)}
                    className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary ${
                      selected ? "bg-primary text-on-primary shadow-sm" : "text-ink-muted hover:text-ink"
                    }`}
                  >
                    <PlatformDot platform={tab.id} />
                    <span>{tab.label}</span>
                  </button>
                );
              })}
            </div>
          ) : (
            <PlatformBadge platform="Codeforces" />
          )}

          <div className="relative w-full max-w-xs">
            <Search
              className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-ink-subtle"
              aria-hidden="true"
            />
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search student or handle..."
              aria-label="Search results"
              className="cp-input w-full py-1.5 !pl-9 text-xs"
            />
          </div>
        </div>

        {/* Contest sub-tabs inside the active platform */}
        {isContest && activeContests.length > 0 ? (
          <div className="flex flex-wrap items-center gap-2 border-t border-outline-variant/60 pt-3">
            <span className="text-[11px] font-semibold uppercase tracking-wide text-ink-subtle mr-1">
              Contest:
            </span>
            {activeContests.map((contest) => {
              const cKey = getContestSelectionKey(contest);
              const selected = cKey === activeContestKey;
              const cRows = activePlatformTask?.resultsByContest?.[cKey] || activePlatformTask?.results || [];
              const flaggedInContest = cRows.filter((r) => r.statusType && r.statusType !== "SUCCESS").length;
              const d = formatDdMmYyyy(contest.contestDate);
              const pillLabel = d ? `${d} ${contest.contestTitle}` : contest.contestTitle;
              return (
                <button
                  key={cKey}
                  type="button"
                  aria-pressed={selected}
                  title={`${contest.contestTitle}${contest.startIst ? ` (${contest.startIst})` : ""}`}
                  onClick={() =>
                    setSelectedContestKeyByPlatform((prev) => ({
                      ...prev,
                      [activeTab]: cKey,
                    }))
                  }
                  className={`inline-flex max-w-full items-center gap-1.5 rounded-lg border px-2.5 py-1 text-xs font-semibold transition ${
                    selected
                      ? "border-primary bg-primary-tint text-on-primary-tint"
                      : "border-outline-variant bg-surface-low text-ink-muted hover:border-primary hover:text-ink"
                  }`}
                >
                  <span className="truncate max-w-[260px]">{pillLabel}</span>
                  {flaggedInContest > 0 ? (
                    <span className="rounded-full bg-warning-container px-1.5 py-0.5 font-mono text-[10px] font-bold text-on-warning-container tabular-nums shrink-0">
                      {flaggedInContest}
                    </span>
                  ) : null}
                </button>
              );
            })}
          </div>
        ) : null}

        {/* Status Filter Chips (.filter-chip) */}
        <div className="flex flex-wrap items-center gap-2">
          {FILTER_CHIPS.map((chip) => {
            const active = filter === chip.id;
            return (
              <button
                key={chip.id}
                type="button"
                data-filter={chip.id}
                aria-pressed={active}
                onClick={() => setFilter(chip.id)}
                className={`filter-chip inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary ${
                  active
                    ? "border-primary bg-primary-tint text-on-primary-tint"
                    : "border-outline-variant bg-surface-low text-ink-muted hover:border-primary hover:text-ink"
                }`}
              >
                <span>{chip.label}</span>
                <span className="font-mono text-[11px] opacity-80 tabular-nums">{filterCounts[chip.id]}</span>
              </button>
            );
          })}
        </div>

        {/* Table */}
        <div className="overflow-x-auto rounded-xl border border-outline-variant">
          <table className="w-full border-collapse text-left text-sm">
            <thead>
              <tr className="border-b border-outline-variant bg-surface-low text-xs font-semibold uppercase tracking-wide text-ink-muted">
                <th className="px-4 py-3 w-12">#</th>
                <th className="px-4 py-3">Register Number</th>
                <th className="px-4 py-3">Student Name</th>
                <th className="px-4 py-3">{isContest ? `${activeTab} Handle` : "Codeforces Handle"}</th>
                {isContest ? <th className="px-4 py-3">Attended</th> : null}
                <th className="px-4 py-3">Problems Solved</th>
                <th className="px-4 py-3">Notes</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/60">
              {filteredSingleRows.length === 0 ? (
                <tr>
                  <td colSpan={isContest ? 7 : 6} className="px-4 py-10 text-center text-sm text-ink-muted">
                    No rows match the current filter.
                  </td>
                </tr>
              ) : (
                filteredSingleRows.map((row, idx) => {
                  const st = row.statusType || "SUCCESS";
                  const isPending = row.problemsSolved === "Pending" || row.attended === "Pending";
                  const isIncomplete = st === "INCOMPLETE" || row.problemsSolved === "Incomplete" || isPending;
                  const isHardErr =
                    st === "BLOCKED" ||
                    st === "TEMP_ERROR" ||
                    st === "INVALID_USER" ||
                    row.problemsSolved === "Error" ||
                    row.attended === "Error";
                  const numeric = st === "SUCCESS" ? Number(row.problemsSolved) : NaN;
                  const solvedDisplay =
                    st === "INVALID_USER"
                      ? "Check username"
                      : isPending
                        ? "Pending"
                        : isIncomplete
                          ? "Incomplete"
                          : row.problemsSolved;
                  const noteText =
                    row.hint && row.note && !row.note.includes(row.hint)
                      ? `${row.note} (${row.hint})`
                      : row.note || row.hint || "";

                  return (
                    <tr
                      key={row.registerNumber}
                      className={
                        isHardErr
                          ? "bg-error-container/30"
                          : isIncomplete
                            ? "bg-info-container/20"
                            : "hover:bg-surface-low/60 transition-colors"
                      }
                    >
                      <td className="px-4 py-3 font-mono text-xs text-ink-subtle tabular-nums">{idx + 1}</td>
                      <td className="px-4 py-3">
                        <code className="rounded-md border border-outline-variant bg-surface-low px-2 py-0.5 font-mono text-xs text-ink tabular-nums">
                          {row.registerNumber}
                        </code>
                      </td>
                      <td className="px-4 py-3 font-medium text-ink whitespace-nowrap">{row.studentName}</td>
                      <td className="px-4 py-3 font-mono text-xs text-ink">
                        {row.handle ? row.handle : <StatusChip value="Blank" statusType="INVALID_USER" />}
                      </td>
                      {isContest ? (
                        <td className="px-4 py-3">
                          <StatusChip value={row.attended} statusType={st} />
                        </td>
                      ) : null}
                      <td className="px-4 py-3">
                        {!isContest && Number.isFinite(numeric) ? (
                          <div className="flex items-center gap-3">
                            <span className="w-8 font-mono text-sm font-bold text-ink tabular-nums">{numeric}</span>
                            <ScoreBar value={numeric} max={maxSolved} colorClass="bg-info" />
                          </div>
                        ) : (
                          <StatusChip value={solvedDisplay} statusType={st} />
                        )}
                      </td>
                      <td className="px-4 py-3 text-xs text-ink-muted">{noteText}</td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>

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
