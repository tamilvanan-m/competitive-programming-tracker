import { useEffect, useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  Award,
  Check,
  CheckCircle2,
  Download,
  Play,
  RefreshCw,
  Search,
  UploadCloud,
} from "lucide-react";
import { PLATFORM_META, getTodayIst, handleTabKeyDown, shiftDateStr } from "../constants";
import { ProgressCard } from "./ProgressCard";
import { PlatformDot, RankBadge, ScoreBar, StatusChip } from "./StatusChip";

export function RankingView({
  preview,
  activeJobId,
  unparsedSelected,
  hasFileInMemory,
  reparsing,
  onReparse,
  onGoToStudents,
  parsedPlatforms,
  rankingPlatforms,
  onToggleRankingPlatform,
  onNarrowToCodeforces,
  metric,
  setMetric,
  startDate,
  setStartDate,
  endDate,
  setEndDate,
  task,
  running,
  error,
  downloaded,
  downloading,
  onStartRanking,
  onRetry,
  onDownload,
}) {
  const [activeTab, setActiveTab] = useState("COMBINED");
  const [search, setSearch] = useState("");

  const todayIst = getTodayIst();
  const tempDeleted = Boolean(preview && !activeJobId);
  const ranking = task?.ranking;
  const isCompleted = task?.status === "COMPLETED" && Boolean(ranking);
  const isRating = ranking?.metric === "RATING";
  const retryableCount = ranking?.totalRetryableCount ?? 0;

  const canUseDateRange = rankingPlatforms.length === 1 && rankingPlatforms[0] === "Codeforces";
  const cfParsed = parsedPlatforms.includes("Codeforces");

  const metricTabs = useMemo(
    () => [
      { id: "RATING", label: "Rating (scaled /100)", disabled: false },
      { id: "SOLVED_ALL_TIME", label: "All-time solved", disabled: false },
      { id: "SOLVED_DATE_RANGE", label: "Date range solved", disabled: !canUseDateRange },
    ],
    [canUseDateRange]
  );

  const platformTabs = useMemo(() => {
    if (!ranking) return [];
    const items = [];
    if (ranking.platforms.length > 1) {
      items.push({ id: "COMBINED", label: "Combined" });
    }
    ranking.platforms.forEach((p) => items.push({ id: p, label: p }));
    return items;
  }, [ranking]);

  useEffect(() => {
    if (!ranking) return;
    if (!platformTabs.some((t) => t.id === activeTab)) {
      setActiveTab(platformTabs[0]?.id || "COMBINED");
    }
  }, [ranking, platformTabs, activeTab]);

  useEffect(() => {
    if (metric === "SOLVED_DATE_RANGE" && !canUseDateRange) {
      setMetric("RATING");
    }
  }, [canUseDateRange, metric, setMetric]);

  const isCombined = activeTab === "COMBINED";
  const rawRows = ranking ? (isCombined ? ranking.combinedRows || [] : ranking.platformRows?.[activeTab] || []) : [];

  const filteredRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return rawRows;
    return rawRows.filter((row) => {
      if (row.registerNumber?.toLowerCase().includes(q)) return true;
      if (row.studentName?.toLowerCase().includes(q)) return true;
      return Object.values(row.handles || {}).some((h) => h && String(h).toLowerCase().includes(q));
    });
  }, [rawRows, search]);

  const maxSolvedDisplay = useMemo(() => {
    if (!ranking || isRating) return 1;
    let max = 0;
    rawRows.forEach((row) => {
      if (row.hasError) return;
      const val = isCombined ? Number(row.scoreDisplay) : Number(row.rawDisplayByPlatform?.[activeTab]);
      if (Number.isFinite(val) && val > max) max = val;
    });
    return max || 1;
  }, [ranking, isRating, rawRows, isCombined, activeTab]);

  const maxSolvedByPlatform = useMemo(() => {
    const map = {};
    if (!ranking || isRating) return map;
    ranking.platforms.forEach((p) => {
      let max = 0;
      (ranking.platformRows?.[p] || []).forEach((row) => {
        const n = Number(row.rawDisplayByPlatform?.[p]);
        if (Number.isFinite(n) && row.cellStatusByPlatform?.[p] === "SUCCESS" && n > max) {
          max = n;
        }
      });
      map[p] = max;
    });
    return map;
  }, [ranking, isRating]);

  if (!preview) {
    return (
      <section className="cp-card flex flex-col items-center justify-center py-14 text-center">
        <div className="flex h-12 w-12 items-center justify-center rounded-xl border border-line bg-well text-ink-subtle">
          <Award className="h-6 w-6" aria-hidden="true" />
        </div>
        <h2 className="mt-4 font-display text-lg font-semibold text-ink">No workbook loaded yet</h2>
        <p className="mt-1 max-w-md text-sm text-ink-muted">
          Upload a student roster on the Students tab to compute per-platform and combined rankings.
        </p>
        <button type="button" onClick={onGoToStudents} className="cp-btn-lime mt-5">
          <UploadCloud className="h-4 w-4" aria-hidden="true" />
          <span>Go to Students</span>
        </button>
      </section>
    );
  }

  const platformProgressEntries = Object.entries(task?.platformProgress || {});
  const errCount = rawRows.filter((r) => r.hasError).length;

  function applyRangePreset(days) {
    const end = getTodayIst();
    setStartDate(shiftDateStr(end, -(days - 1)));
    setEndDate(end);
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="space-y-5"
    >
      {unparsedSelected.length > 0 ? (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink">
          <div className="flex items-start gap-2">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>
              <strong>{unparsedSelected.join(", ")}</strong> selected above but not parsed in this upload yet.
            </span>
          </div>
          {hasFileInMemory ? (
            <button
              type="button"
              disabled={reparsing}
              onClick={onReparse}
              className="inline-flex items-center gap-1.5 rounded-lg border border-status-warning/40 bg-surface px-3 py-1.5 text-xs font-semibold text-status-warning-ink hover:bg-elevated disabled:opacity-50"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${reparsing ? "animate-spin" : ""}`} aria-hidden="true" />
              <span>{reparsing ? "Re-parsing..." : "Re-parse Workbook"}</span>
            </button>
          ) : null}
        </div>
      ) : null}

      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Temp file was deleted after export. Re-upload your downloaded workbook to run new rankings or exports.</span>
        </div>
      ) : null}

      {/* Controls Card */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="font-display text-lg font-semibold text-ink">Batch Ranking</h2>
            <p className="mt-0.5 text-xs text-ink-muted sm:text-sm">
              Matches students by Register Number. Rating scales each platform to 100 using the group&apos;s highest
              rating; failed cells show Incomplete, never 0.
            </p>
          </div>
        </div>

        {/* Ranking Platform Subset Checkboxes */}
        <div className="space-y-1.5">
          <span className="block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
            Platforms Included in Ranking
          </span>
          <div className="flex flex-wrap gap-2">
            {parsedPlatforms.map((platform) => {
              const meta = PLATFORM_META[platform];
              const checked = rankingPlatforms.includes(platform);
              return (
                <button
                  key={platform}
                  type="button"
                  role="checkbox"
                  aria-checked={checked}
                  onClick={() => onToggleRankingPlatform(platform)}
                  className={`inline-flex items-center gap-2 rounded-lg border px-3 py-1.5 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent ${
                    checked ? meta.activeCardClass : "border-line bg-well text-ink-muted hover:border-line-strong hover:text-ink"
                  }`}
                >
                  <span
                    className={`inline-flex h-4 w-4 items-center justify-center rounded border ${
                      checked ? meta.checkboxActiveClass : "border-line-strong bg-surface text-transparent"
                    }`}
                    aria-hidden="true"
                  >
                    <Check className="h-2.5 w-2.5 stroke-[3]" />
                  </span>
                  <span className={checked ? meta.textClass : ""}>{platform}</span>
                </button>
              );
            })}
          </div>
        </div>

        {/* Rank By Segmented Tablist */}
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div className="space-y-1.5">
            <span className="block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">Rank By</span>
            <div
              role="tablist"
              aria-label="Ranking metric"
              className="inline-flex flex-wrap gap-1 rounded-lg border border-line bg-well p-1"
            >
              {metricTabs.map((tab) => {
                const selected = metric === tab.id;
                return (
                  <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    data-tab-id={tab.id}
                    id={tab.id === "RATING" ? "tab-rating" : tab.id === "SOLVED_ALL_TIME" ? "tab-solved" : undefined}
                    aria-selected={selected}
                    aria-disabled={tab.disabled || undefined}
                    disabled={tab.disabled}
                    tabIndex={selected ? 0 : -1}
                    onClick={() => setMetric(tab.id)}
                    onKeyDown={(e) => handleTabKeyDown(e, metricTabs, metric, setMetric)}
                    className={`rounded-md px-3 py-1.5 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent disabled:cursor-not-allowed disabled:opacity-40 ${
                      selected
                        ? "bg-surface text-ink shadow-sm border border-line-strong"
                        : "text-ink-muted hover:text-ink"
                    }`}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>
            {!canUseDateRange && cfParsed ? (
              <div className="flex flex-wrap items-center gap-2 pt-0.5 text-[11px] text-ink-subtle">
                <span>Date range solved requires Codeforces only.</span>
                <button
                  type="button"
                  onClick={onNarrowToCodeforces}
                  className="font-semibold text-cf hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent rounded"
                >
                  Narrow to Codeforces
                </button>
              </div>
            ) : null}
          </div>

          <button
            type="button"
            disabled={running || tempDeleted || rankingPlatforms.length === 0}
            onClick={onStartRanking}
            className="cp-btn-lime"
          >
            <Play className="h-4 w-4" aria-hidden="true" />
            <span>{running ? "Running in Parallel..." : isCompleted ? "Compute Again" : "Compute Ranking"}</span>
          </button>
        </div>

        {/* Date Range Inputs when metric === SOLVED_DATE_RANGE */}
        {metric === "SOLVED_DATE_RANGE" ? (
          <div className="flex flex-wrap items-end gap-3 border-t border-line/70 pt-3">
            <div>
              <label
                htmlFor="rank-range-start"
                className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
              >
                From (IST)
              </label>
              <input
                id="rank-range-start"
                type="date"
                value={startDate}
                max={todayIst}
                onChange={(e) => setStartDate(e.target.value)}
                className="cp-input"
              />
            </div>
            <div>
              <label
                htmlFor="rank-range-end"
                className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
              >
                To (IST)
              </label>
              <input
                id="rank-range-end"
                type="date"
                value={endDate}
                max={todayIst}
                onChange={(e) => setEndDate(e.target.value)}
                className="cp-input"
              />
            </div>
            <div className="flex items-center gap-1.5 pb-0.5">
              {[7, 30, 90].map((d) => (
                <button
                  key={d}
                  type="button"
                  onClick={() => applyRangePreset(d)}
                  className="rounded-full border border-line-strong bg-well px-2.5 py-1 text-xs font-medium text-ink-muted hover:bg-elevated hover:text-ink"
                >
                  Last {d}d
                </button>
              ))}
            </div>
          </div>
        ) : null}

        {error ? (
          <div
            role="alert"
            className="flex items-start gap-2.5 rounded-lg border border-status-error/30 bg-status-error-bg px-3.5 py-2.5 text-sm text-status-error-ink"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{error}</span>
          </div>
        ) : null}
      </section>

      {/* Parallel Progress Cards */}
      {platformProgressEntries.length > 0 ? (
        <section aria-label="Ranking fetch progress" className="space-y-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-ink-subtle">Fetch Progress</h3>
            {retryableCount > 0 ? (
              <button
                type="button"
                disabled={running || tempDeleted}
                onClick={onRetry}
                className="cp-btn-secondary px-3 py-1 text-xs"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${running ? "animate-spin" : ""}`} aria-hidden="true" />
                <span>Retry Failed Only ({retryableCount})</span>
              </button>
            ) : null}
          </div>
          <div
            className={`grid grid-cols-1 gap-3 ${
              platformProgressEntries.length === 2
                ? "md:grid-cols-2"
                : platformProgressEntries.length >= 3
                  ? "md:grid-cols-3"
                  : ""
            }`}
          >
            {platformProgressEntries.map(([platform, p]) => (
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
              />
            ))}
          </div>
        </section>
      ) : null}

      {/* Completed Ranking Table */}
      {isCompleted ? (
        <section className="cp-card space-y-4">
          {/* Partial Warning Banner */}
          {ranking.warningMessage ? (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink"
            >
              <div className="flex items-start gap-2.5">
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>
                  <strong>{ranking.partial ? "Partial Ranking:" : "Ranking Notice:"}</strong> {ranking.warningMessage}
                </span>
              </div>
              {retryableCount > 0 ? (
                <button
                  type="button"
                  disabled={running || tempDeleted}
                  onClick={onRetry}
                  className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-status-warning/40 bg-surface px-3 py-1.5 text-xs font-semibold text-status-warning-ink hover:bg-elevated disabled:opacity-50"
                >
                  <RefreshCw className={`h-3.5 w-3.5 ${running ? "animate-spin" : ""}`} aria-hidden="true" />
                  <span>Retry Failed Only ({retryableCount})</span>
                </button>
              ) : null}
            </div>
          ) : null}

          {/* Platform Tabs + Actions */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div
              role="tablist"
              aria-label="Ranking platform view"
              className="inline-flex flex-wrap gap-1 rounded-lg border border-line bg-well p-1"
            >
              {platformTabs.map((tab) => {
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
                    onKeyDown={(e) => handleTabKeyDown(e, platformTabs, activeTab, setActiveTab)}
                    className={`inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent ${
                      selected
                        ? "bg-surface text-ink shadow-sm border border-line-strong"
                        : "text-ink-muted hover:text-ink"
                    }`}
                  >
                    {tab.id !== "COMBINED" ? <PlatformDot platform={tab.id} /> : null}
                    <span>{tab.label}</span>
                  </button>
                );
              })}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={running || tempDeleted || retryableCount === 0}
                onClick={onRetry}
                className="cp-btn-secondary px-3 py-1.5 text-xs"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${running ? "animate-spin" : ""}`} aria-hidden="true" />
                <span>Retry Failed Only ({retryableCount})</span>
              </button>
              <button
                type="button"
                disabled={running || tempDeleted || downloaded || downloading}
                onClick={onDownload}
                className="cp-btn-lime px-3.5 py-1.5 text-xs"
              >
                <Download className="h-3.5 w-3.5" aria-hidden="true" />
                <span>
                  {downloading ? "Preparing .xlsx..." : downloaded ? "Downloaded & Deleted" : "Download Ranking .xlsx"}
                </span>
              </button>
            </div>
          </div>

          <p className="text-[11px] text-ink-subtle">
            Note: Downloading exports per-platform and combined ranking sheets and immediately deletes the server&apos;s
            temporary upload folder.
          </p>

          {downloaded ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-status-success/30 bg-status-success-bg px-3.5 py-2.5 text-xs text-status-success-ink">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Ranking workbook exported and temporary upload folder deleted from the server.</span>
            </div>
          ) : null}

          {/* Group Maximum Summary Pills + Search */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="cp-pill">
                Metric: <strong className="text-ink">{ranking.metricLabel}</strong>
              </span>
              {(isCombined ? ranking.platforms : [activeTab]).map((p) => (
                <span key={p} className="cp-pill">
                  <PlatformDot platform={p} />
                  <span>{p} Max:</span>
                  <strong className="font-mono text-ink tabular-nums">
                    {isRating ? ranking.maxRatingByPlatform?.[p] ?? 0 : maxSolvedByPlatform[p] ?? 0}
                  </strong>
                </span>
              ))}
              {errCount > 0 ? (
                <span className="cp-pill border-status-warning/30 bg-status-warning-bg text-status-warning-ink">
                  Incomplete / Errors: <strong className="font-mono tabular-nums">{errCount}</strong>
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
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search student or handle..."
                aria-label="Search ranking rows"
                className="cp-input w-full py-1.5 pl-8 text-xs"
              />
            </div>
          </div>

          {/* Leaderboard Table */}
          <div
            id={isRating ? "panel-rating" : "panel-solved"}
            className="overflow-x-auto rounded-lg border border-line"
          >
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-line bg-well text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
                  <th className="px-3.5 py-2.5 w-20">Rank</th>
                  <th className="px-3.5 py-2.5">Register Number</th>
                  <th className="px-3.5 py-2.5">Student Name</th>
                  {isCombined ? (
                    <>
                      <th className="px-3.5 py-2.5">{isRating ? "Score /100" : "Total Solved"}</th>
                      {ranking.platforms.map((p) => (
                        <th key={p} className="px-3.5 py-2.5">
                          <span className="inline-flex items-center gap-1.5">
                            <PlatformDot platform={p} />
                            <span>{p}</span>
                          </span>
                        </th>
                      ))}
                    </>
                  ) : (
                    <>
                      <th className="px-3.5 py-2.5">{activeTab} Handle</th>
                      <th className="px-3.5 py-2.5">{isRating ? "Rating" : "Problems Solved"}</th>
                      {isRating ? <th className="px-3.5 py-2.5">Scaled /100</th> : null}
                    </>
                  )}
                  <th className="px-3.5 py-2.5">Notes</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line/70">
                {filteredRows.length === 0 ? (
                  <tr>
                    <td
                      colSpan={isCombined ? 5 + ranking.platforms.length : isRating ? 7 : 6}
                      className="px-4 py-8 text-center text-sm text-ink-muted"
                    >
                      No students match &ldquo;{search}&rdquo;.
                    </td>
                  </tr>
                ) : (
                  filteredRows.map((row) => {
                    const combinedNumeric = Number(row.scoreDisplay);
                    const singleRaw = row.rawDisplayByPlatform?.[activeTab] || "";
                    const singleStatus = row.cellStatusByPlatform?.[activeTab];
                    const singleHasScaled =
                      row.scaledByPlatform && Object.prototype.hasOwnProperty.call(row.scaledByPlatform, activeTab);
                    const singleScaled = singleHasScaled ? Number(row.scaledByPlatform[activeTab]) : NaN;
                    const singleNumeric = Number(singleRaw);

                    return (
                      <tr
                        key={row.registerNumber}
                        className={row.hasError ? "bg-status-warning-bg/20" : "hover:bg-elevated/40 transition-colors"}
                      >
                        <td className="px-3.5 py-2.5">
                          <RankBadge rankDisplay={row.rankDisplay} hasError={row.hasError} />
                        </td>
                        <td className="px-3.5 py-2.5">
                          <code className="rounded bg-well border border-line px-2 py-0.5 font-mono text-xs text-ink tabular-nums">
                            {row.registerNumber}
                          </code>
                        </td>
                        <td className="px-3.5 py-2.5 font-medium text-ink whitespace-nowrap">{row.studentName}</td>

                        {isCombined ? (
                          <>
                            <td className="px-3.5 py-2.5">
                              {!row.hasError && Number.isFinite(combinedNumeric) ? (
                                <div className="flex items-center gap-3">
                                  <span className="w-14 font-mono text-sm font-bold text-ink tabular-nums">
                                    {isRating ? combinedNumeric.toFixed(1) : row.scoreDisplay}
                                  </span>
                                  <ScoreBar
                                    value={combinedNumeric}
                                    max={isRating ? 100 : maxSolvedDisplay}
                                    colorClass="bg-lime-accent"
                                  />
                                </div>
                              ) : (
                                <StatusChip value={row.scoreDisplay || "Incomplete"} statusType="INCOMPLETE" />
                              )}
                            </td>
                            {ranking.platforms.map((p) => {
                              const rawVal = row.rawDisplayByPlatform?.[p] || "";
                              const cellStatus = row.cellStatusByPlatform?.[p];
                              const hasScaled =
                                row.scaledByPlatform && Object.prototype.hasOwnProperty.call(row.scaledByPlatform, p);
                              const isGoodCell =
                                cellStatus === "SUCCESS" || (!cellStatus && hasScaled);

                              return (
                                <td key={p} className="px-3.5 py-2.5">
                                  {isRating && hasScaled ? (
                                    <div className="flex items-baseline gap-2 font-mono tabular-nums whitespace-nowrap">
                                      <span className="text-sm font-semibold text-ink">
                                        {Number(row.scaledByPlatform[p]).toFixed(1)}
                                      </span>
                                      <span className="text-xs text-ink-subtle">{rawVal}</span>
                                    </div>
                                  ) : isGoodCell && !isRating && Number.isFinite(Number(rawVal)) && rawVal !== "" ? (
                                    <span className="font-mono text-sm font-semibold text-ink tabular-nums">{rawVal}</span>
                                  ) : (
                                    <StatusChip value={rawVal || "Incomplete"} statusType={cellStatus} />
                                  )}
                                </td>
                              );
                            })}
                          </>
                        ) : (
                          <>
                            <td className="px-3.5 py-2.5 font-mono text-xs text-ink">
                              {row.handles?.[activeTab] ? (
                                row.handles[activeTab]
                              ) : (
                                <StatusChip value="Blank" statusType="INVALID_USER" />
                              )}
                            </td>
                            <td className="px-3.5 py-2.5">
                              {!isRating && singleStatus === "SUCCESS" && Number.isFinite(singleNumeric) && singleRaw !== "" ? (
                                <div className="flex items-center gap-3">
                                  <span className="w-10 font-mono text-sm font-bold text-ink tabular-nums">
                                    {singleRaw}
                                  </span>
                                  <ScoreBar
                                    value={singleNumeric}
                                    max={maxSolvedDisplay}
                                    colorClass={PLATFORM_META[activeTab]?.barClass || "bg-lime-accent"}
                                  />
                                </div>
                              ) : (
                                <StatusChip value={singleRaw || "Incomplete"} statusType={singleStatus} />
                              )}
                            </td>
                            {isRating ? (
                              <td className="px-3.5 py-2.5">
                                {Number.isFinite(singleScaled) ? (
                                  <div className="flex items-center gap-3">
                                    <span className="w-14 font-mono text-sm font-bold text-ink tabular-nums">
                                      {singleScaled.toFixed(1)}
                                    </span>
                                    <ScoreBar value={singleScaled} max={100} colorClass="bg-lime-accent" />
                                  </div>
                                ) : (
                                  <StatusChip value={singleRaw || "Incomplete"} statusType={singleStatus} />
                                )}
                              </td>
                            ) : null}
                          </>
                        )}

                        <td className="px-3.5 py-2.5 text-xs text-ink-muted">{row.notes || ""}</td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}
    </motion.div>
  );
}
