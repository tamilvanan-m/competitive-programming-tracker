import { useEffect, useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  Download,
  Play,
  RefreshCw,
  Search,
  Trophy,
  UploadCloud,
} from "lucide-react";
import { PLATFORM_META, classifyRowFilter, handleTabKeyDown } from "../constants";
import { ProgressCard } from "./ProgressCard";
import { PlatformDot, StatusChip } from "./StatusChip";

const FILTER_CHIPS = [
  { id: "all", label: "All" },
  { id: "success", label: "Success" },
  { id: "blocked", label: "Blocked" },
  { id: "check", label: "Check username" },
  { id: "incomplete", label: "Incomplete" },
];

export function ContestView({
  preview,
  activeJobId,
  selectedPlatforms,
  unparsedSelected,
  hasFileInMemory,
  reparsing,
  onReparse,
  onGoToStudents,
  contestDate,
  setContestDate,
  searchingContests,
  contestsByPlatform,
  selectedContestByPlatform,
  setSelectedContestByPlatform,
  contestLookupErrorByPlatform,
  contestError,
  contestTasks,
  runningByPlatform,
  downloadedTaskIds,
  downloadingByPlatform,
  onFindContests,
  onStartContestFetch,
  onRetryPlatform,
  onRetryAllFailed,
  onDownloadPlatform,
}) {
  const activeParsedPlatforms = useMemo(
    () => selectedPlatforms.filter((p) => preview?.selectedPlatforms?.includes(p)),
    [selectedPlatforms, preview]
  );

  const [resultTab, setResultTab] = useState("COMBINED");
  const [filter, setFilter] = useState("all");
  const [search, setSearch] = useState("");

  const platformsWithResults = useMemo(
    () =>
      activeParsedPlatforms.filter(
        (p) => contestTasks[p]?.status === "COMPLETED" && Array.isArray(contestTasks[p]?.results)
      ),
    [activeParsedPlatforms, contestTasks]
  );

  const tabItems = useMemo(() => {
    if (platformsWithResults.length === 0) return [];
    const items = [];
    if (platformsWithResults.length > 1) {
      items.push({ id: "COMBINED", label: "Combined" });
    }
    platformsWithResults.forEach((p) => items.push({ id: p, label: p }));
    return items;
  }, [platformsWithResults]);

  useEffect(() => {
    if (tabItems.length === 0) return;
    if (!tabItems.some((t) => t.id === resultTab)) {
      setResultTab(tabItems[0].id);
    }
  }, [tabItems, resultTab]);

  // Active single-platform rows & filter counts (must run before early returns)
  const singleTask = resultTab !== "COMBINED" ? contestTasks[resultTab] : null;
  const singleResults = singleTask?.results || [];

  const filterCounts = useMemo(() => {
    const counts = { all: 0, success: 0, blocked: 0, check: 0, incomplete: 0 };
    if (resultTab === "COMBINED") return counts;
    singleResults.forEach((row) => {
      counts.all += 1;
      const bucket = classifyRowFilter(row);
      counts[bucket] += 1;
    });
    return counts;
  }, [resultTab, singleResults]);

  const filteredSingleRows = useMemo(() => {
    if (resultTab === "COMBINED") return [];
    const q = search.trim().toLowerCase();
    return singleResults.filter((row) => {
      if (filter !== "all" && classifyRowFilter(row) !== filter) return false;
      if (!q) return true;
      return (
        row.registerNumber?.toLowerCase().includes(q) ||
        row.studentName?.toLowerCase().includes(q) ||
        row.handle?.toLowerCase().includes(q)
      );
    });
  }, [resultTab, singleResults, filter, search]);

  // Combined rows grouped by register number
  const combinedRows = useMemo(() => {
    if (!preview || resultTab !== "COMBINED" || platformsWithResults.length === 0) return [];
    const byReg = new Map();
    (preview.students || []).forEach((s) => {
      byReg.set(s.registerNumber, {
        registerNumber: s.registerNumber,
        studentName: s.displayName,
        cells: {},
      });
    });
    platformsWithResults.forEach((platform) => {
      (contestTasks[platform]?.results || []).forEach((row) => {
        if (!byReg.has(row.registerNumber)) {
          byReg.set(row.registerNumber, {
            registerNumber: row.registerNumber,
            studentName: row.studentName,
            cells: {},
          });
        }
        byReg.get(row.registerNumber).cells[platform] = row;
      });
    });
    const list = Array.from(byReg.values());
    const q = search.trim().toLowerCase();
    return list.filter((entry) => {
      if (filter !== "all") {
        const matchesFilter = platformsWithResults.some((p) => {
          const cell = entry.cells[p];
          return cell ? classifyRowFilter(cell) === filter : false;
        });
        if (!matchesFilter) return false;
      }
      if (!q) return true;
      if (entry.registerNumber?.toLowerCase().includes(q)) return true;
      if (entry.studentName?.toLowerCase().includes(q)) return true;
      return platformsWithResults.some((p) => entry.cells[p]?.handle?.toLowerCase().includes(q));
    });
  }, [resultTab, platformsWithResults, preview, contestTasks, filter, search]);

  if (!preview) {
    return (
      <section className="cp-card flex flex-col items-center justify-center py-14 text-center">
        <div className="flex h-12 w-12 items-center justify-center rounded-xl border border-line bg-well text-ink-subtle">
          <Trophy className="h-6 w-6" aria-hidden="true" />
        </div>
        <h2 className="mt-4 font-display text-lg font-semibold text-ink">No workbook loaded yet</h2>
        <p className="mt-1 max-w-md text-sm text-ink-muted">
          Upload a student roster on the Students tab to look up contests and check attendance in parallel.
        </p>
        <button type="button" onClick={onGoToStudents} className="cp-btn-lime mt-5">
          <UploadCloud className="h-4 w-4" aria-hidden="true" />
          <span>Go to Students</span>
        </button>
      </section>
    );
  }

  if (selectedPlatforms.length === 0) {
    return (
      <section className="cp-card py-12 text-center">
        <h2 className="font-display text-base font-semibold text-ink">Select at least one platform</h2>
        <p className="mt-1 text-sm text-ink-muted">Toggle Codeforces, LeetCode, or CodeChef in the strip above.</p>
      </section>
    );
  }

  const anyRunning = activeParsedPlatforms.some((p) => runningByPlatform[p]);
  const hasAnySelectedContest = activeParsedPlatforms.some((p) => Boolean(selectedContestByPlatform[p]));
  const totalRetryable = activeParsedPlatforms.reduce((sum, p) => {
    const t = contestTasks[p];
    if (!t) return sum;
    const count =
      typeof t.retryableCount === "number"
        ? t.retryableCount
        : (t.results || []).filter((r) => r.statusType === "BLOCKED" || r.statusType === "TEMP_ERROR").length;
    return sum + count;
  }, 0);

  const anyTaskVisible = activeParsedPlatforms.some((p) => Boolean(contestTasks[p]));
  const tempDeleted = !activeJobId;

  function getRowRetryable(task) {
    if (!task) return 0;
    return typeof task.retryableCount === "number"
      ? task.retryableCount
      : (task.results || []).filter((r) => r.statusType === "BLOCKED" || r.statusType === "TEMP_ERROR").length;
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
              <strong>{unparsedSelected.join(", ")}</strong> selected but not parsed in the current upload.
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
          ) : (
            <button type="button" onClick={onGoToStudents} className="cp-btn-secondary px-3 py-1.5 text-xs">
              Re-upload on Students
            </button>
          )}
        </div>
      ) : null}

      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Temp file was deleted after download. Re-upload your downloaded workbook to run new fetches or exports.</span>
        </div>
      ) : null}

      {/* Contest Lookup Controls */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="font-display text-lg font-semibold text-ink">Contest Attendance (IST)</h2>
            <p className="mt-0.5 text-xs text-ink-muted sm:text-sm">
              Pick an IST contest date to query all selected platforms in parallel. Each platform runs its own queue and retry.
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-end gap-3">
          <div>
            <label
              htmlFor="contest-date-ist"
              className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
            >
              Contest Date (IST)
            </label>
            <input
              id="contest-date-ist"
              type="date"
              value={contestDate}
              onChange={(e) => setContestDate(e.target.value)}
              className="cp-input"
            />
          </div>

          <button
            type="button"
            disabled={searchingContests || anyRunning || activeParsedPlatforms.length === 0}
            onClick={onFindContests}
            className="cp-btn-secondary"
          >
            <Search className="h-4 w-4" aria-hidden="true" />
            <span>{searchingContests ? "Searching..." : "Find Contests"}</span>
          </button>

          <button
            type="button"
            disabled={anyRunning || !hasAnySelectedContest || tempDeleted || activeParsedPlatforms.length === 0}
            onClick={onStartContestFetch}
            className="cp-btn-lime"
          >
            <Play className="h-4 w-4" aria-hidden="true" />
            <span>{anyRunning ? "Fetching in Parallel..." : "Fetch Selected Contests"}</span>
          </button>

          {totalRetryable > 0 ? (
            <button
              type="button"
              disabled={anyRunning || tempDeleted}
              onClick={onRetryAllFailed}
              className="cp-btn-secondary"
            >
              <RefreshCw className={`h-4 w-4 ${anyRunning ? "animate-spin" : ""}`} aria-hidden="true" />
              <span>Retry All Failed ({totalRetryable})</span>
            </button>
          ) : null}
        </div>

        {contestError ? (
          <div
            role="alert"
            className="flex items-start gap-2.5 rounded-lg border border-status-error/30 bg-status-error-bg px-3.5 py-2.5 text-sm text-status-error-ink"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{contestError}</span>
          </div>
        ) : null}

        {/* Per-Platform Contest Dropdowns */}
        {activeParsedPlatforms.length > 0 ? (
          <div
            className={`grid grid-cols-1 gap-3 ${
              activeParsedPlatforms.length === 2
                ? "md:grid-cols-2"
                : activeParsedPlatforms.length >= 3
                  ? "md:grid-cols-3"
                  : ""
            }`}
          >
            {activeParsedPlatforms.map((platform) => {
              const meta = PLATFORM_META[platform];
              const list = contestsByPlatform[platform] || [];
              const lookupErr = contestLookupErrorByPlatform[platform];
              const selectedVal = selectedContestByPlatform[platform] || "";
              const hasSearched = Object.prototype.hasOwnProperty.call(contestsByPlatform, platform);

              return (
                <div key={platform} className="cp-well p-3 space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <span className={`inline-flex items-center gap-1.5 text-xs font-semibold ${meta.textClass}`}>
                      <PlatformDot platform={platform} />
                      <span>{platform}</span>
                    </span>
                    <span className="font-mono text-[11px] text-ink-subtle">
                      {hasSearched ? `${list.length} found` : "Pick date"}
                    </span>
                  </div>

                  {lookupErr ? (
                    <p className="text-xs text-status-error-ink">{lookupErr}</p>
                  ) : list.length > 0 ? (
                    <select
                      aria-label={`${platform} contest`}
                      value={selectedVal}
                      onChange={(e) =>
                        setSelectedContestByPlatform((prev) => ({
                          ...prev,
                          [platform]: e.target.value,
                        }))
                      }
                      className="cp-input w-full text-xs"
                    >
                      {list.map((c) => {
                        const val =
                          platform === "Codeforces" ? String(c.id) : platform === "LeetCode" ? c.titleSlug : c.code;
                        const label = platform === "LeetCode" ? c.title : c.name;
                        return (
                          <option key={val} value={val}>
                            {label} ({c.startTimeIst})
                          </option>
                        );
                      })}
                    </select>
                  ) : (
                    <p className="text-xs text-ink-subtle">
                      {hasSearched
                        ? `No ${platform} contests started on ${contestDate} (IST).`
                        : `Click Find Contests to load ${platform} contests.`}
                    </p>
                  )}
                </div>
              );
            })}
          </div>
        ) : null}
      </section>

      {/* Parallel Progress Cards */}
      {anyTaskVisible ? (
        <section aria-label="Fetch progress" className="space-y-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-ink-subtle">Fetch Progress</h3>
            <span className="font-mono text-[11px] text-ink-subtle">Independent per-platform queues</span>
          </div>
          <div
            className={`grid grid-cols-1 gap-3 ${
              activeParsedPlatforms.length === 2
                ? "md:grid-cols-2"
                : activeParsedPlatforms.length >= 3
                  ? "md:grid-cols-3"
                  : ""
            }`}
          >
            {activeParsedPlatforms.map((platform) => {
              const t = contestTasks[platform];
              const total = t?.total || 0;
              const completed = t?.completed || 0;
              const blocked = t?.blockedCount || 0;
              const done = Math.max(0, completed - blocked);
              const remaining = Math.max(0, total - completed);
              const retryable = getRowRetryable(t);
              const isRunning = Boolean(runningByPlatform[platform]);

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
                  detail={
                    isRunning
                      ? t?.currentStudent
                      : t?.status === "FAILED"
                        ? t?.errorMessage || "Task failed"
                        : t?.contestName || "Not started"
                  }
                  retryableCount={retryable}
                  retrying={isRunning}
                  onRetry={() => onRetryPlatform(platform)}
                />
              );
            })}
          </div>
        </section>
      ) : null}

      {/* Completed Results */}
      {platformsWithResults.length > 0 ? (
        <section className="cp-card space-y-4">
          {/* Per-Platform KPI Strip */}
          <div
            className={`grid grid-cols-1 gap-3 ${
              platformsWithResults.length === 2
                ? "md:grid-cols-2"
                : platformsWithResults.length >= 3
                  ? "md:grid-cols-3"
                  : ""
            }`}
          >
            {platformsWithResults.map((platform) => {
              const t = contestTasks[platform];
              const rows = t.results || [];
              const yesCount = rows.filter((r) => r.attended === "Yes").length;
              const solvedTotal = rows.reduce((sum, r) => {
                const n = Number(r.problemsSolved);
                return Number.isFinite(n) && r.statusType === "SUCCESS" ? sum + n : sum;
              }, 0);
              const flagged = rows.filter((r) => r.statusType && r.statusType !== "SUCCESS").length;
              const isDownloaded = Boolean(downloadedTaskIds[t.taskId]);
              const isDownloading = Boolean(downloadingByPlatform[platform]);

              return (
                <div key={platform} className="cp-well p-3.5 space-y-2.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-ink">
                      <PlatformDot platform={platform} />
                      <span className="truncate">{platform}</span>
                    </span>
                    <span className="font-mono text-[11px] text-ink-subtle truncate max-w-[160px]" title={t.contestName}>
                      {t.contestName}
                    </span>
                  </div>
                  <div className="grid grid-cols-3 gap-2 text-center">
                    <div>
                      <div className="font-mono text-base font-bold text-lime-text tabular-nums">
                        {yesCount}/{rows.length}
                      </div>
                      <div className="text-[10px] uppercase tracking-wider text-ink-subtle">Attended</div>
                    </div>
                    <div>
                      <div className="font-mono text-base font-bold text-ink tabular-nums">{solvedTotal}</div>
                      <div className="text-[10px] uppercase tracking-wider text-ink-subtle">Solved</div>
                    </div>
                    <div>
                      <div
                        className={`font-mono text-base font-bold tabular-nums ${
                          flagged > 0 ? "text-status-warning" : "text-ink"
                        }`}
                      >
                        {flagged}
                      </div>
                      <div className="text-[10px] uppercase tracking-wider text-ink-subtle">Flagged</div>
                    </div>
                  </div>
                  <button
                    type="button"
                    disabled={tempDeleted || isDownloaded || isDownloading || Boolean(runningByPlatform[platform])}
                    onClick={() => onDownloadPlatform(platform)}
                    className="cp-btn-secondary w-full py-1.5 text-xs"
                  >
                    <Download className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>
                      {isDownloading
                        ? "Preparing..."
                        : isDownloaded
                          ? "Downloaded"
                          : `Download ${platform} .xlsx`}
                    </span>
                  </button>
                </div>
              );
            })}
          </div>

          <p className="text-[11px] text-ink-subtle">
            Note: Downloading any Excel workbook appends results into the first empty columns and immediately deletes
            the server&apos;s temporary upload folder.
          </p>

          {/* Tabs + Search + Filter Chips */}
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line pt-4">
            <div role="tablist" aria-label="Contest result views" className="inline-flex flex-wrap gap-1 rounded-lg bg-well p-1 border border-line">
              {tabItems.map((tab) => {
                const selected = resultTab === tab.id;
                return (
                  <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    data-tab-id={tab.id}
                    aria-selected={selected}
                    tabIndex={selected ? 0 : -1}
                    onClick={() => setResultTab(tab.id)}
                    onKeyDown={(e) => handleTabKeyDown(e, tabItems, resultTab, setResultTab)}
                    className={`inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent ${
                      selected ? "bg-surface text-ink shadow-sm border border-line-strong" : "text-ink-muted hover:text-ink"
                    }`}
                  >
                    {tab.id !== "COMBINED" ? <PlatformDot platform={tab.id} /> : null}
                    <span>{tab.label}</span>
                  </button>
                );
              })}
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
                aria-label="Filter contest results"
                className="cp-input w-full py-1.5 pl-8 text-xs"
              />
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-1.5">
            {FILTER_CHIPS.map((chip) => {
              const active = filter === chip.id;
              return (
                <button
                  key={chip.id}
                  type="button"
                  data-filter={chip.id}
                  aria-pressed={active}
                  onClick={() => setFilter(chip.id)}
                  className={`filter-chip inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-lime-accent ${
                    active
                      ? "border-lime-accent/60 bg-lime-accent/15 text-lime-text"
                      : "border-line bg-well text-ink-muted hover:border-line-strong hover:text-ink"
                  }`}
                >
                  <span>{chip.label}</span>
                  {resultTab !== "COMBINED" ? (
                    <span className="font-mono text-[11px] opacity-80 tabular-nums">{filterCounts[chip.id]}</span>
                  ) : null}
                </button>
              );
            })}
          </div>

          {/* Results Table */}
          <div className="overflow-x-auto rounded-lg border border-line">
            {resultTab === "COMBINED" ? (
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-line bg-well text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
                    <th className="px-3.5 py-2.5 w-12">#</th>
                    <th className="px-3.5 py-2.5">Register Number</th>
                    <th className="px-3.5 py-2.5">Student Name</th>
                    {platformsWithResults.map((p) => (
                      <th key={p} className="px-3.5 py-2.5">
                        <span className="inline-flex items-center gap-1.5">
                          <PlatformDot platform={p} />
                          <span>{p}</span>
                        </span>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-line/70">
                  {combinedRows.length === 0 ? (
                    <tr>
                      <td
                        colSpan={3 + platformsWithResults.length}
                        className="px-4 py-8 text-center text-sm text-ink-muted"
                      >
                        No rows match the current filter.
                      </td>
                    </tr>
                  ) : (
                    combinedRows.map((entry, idx) => (
                      <tr key={entry.registerNumber} className="hover:bg-elevated/40 transition-colors">
                        <td className="px-3.5 py-2.5 font-mono text-xs text-ink-subtle tabular-nums">{idx + 1}</td>
                        <td className="px-3.5 py-2.5">
                          <code className="rounded bg-well border border-line px-2 py-0.5 font-mono text-xs text-ink tabular-nums">
                            {entry.registerNumber}
                          </code>
                        </td>
                        <td className="px-3.5 py-2.5 font-medium text-ink whitespace-nowrap">{entry.studentName}</td>
                        {platformsWithResults.map((p) => {
                          const cell = entry.cells[p];
                          if (!cell) {
                            return (
                              <td key={p} className="px-3.5 py-2.5">
                                <StatusChip value="—" />
                              </td>
                            );
                          }
                          const st = cell.statusType || "SUCCESS";
                          const solvedLabel =
                            st === "INVALID_USER"
                              ? "Check username"
                              : st === "INCOMPLETE" || cell.problemsSolved === "Incomplete"
                                ? "Incomplete"
                                : cell.problemsSolved;
                          return (
                            <td key={p} className="px-3.5 py-2.5">
                              <div className="flex flex-wrap items-center gap-1.5">
                                <StatusChip value={cell.attended} statusType={st} />
                                {st === "SUCCESS" && cell.attended !== "Error" ? (
                                  <span className="font-mono text-xs text-ink-muted tabular-nums">
                                    {solvedLabel} solved
                                  </span>
                                ) : null}
                              </div>
                            </td>
                          );
                        })}
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            ) : (
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-line bg-well text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
                    <th className="px-3.5 py-2.5 w-12">#</th>
                    <th className="px-3.5 py-2.5">Register Number</th>
                    <th className="px-3.5 py-2.5">Student Name</th>
                    <th className="px-3.5 py-2.5">{resultTab} Handle</th>
                    <th className="px-3.5 py-2.5">Attended</th>
                    <th className="px-3.5 py-2.5">Problems Solved</th>
                    <th className="px-3.5 py-2.5">Notes</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line/70">
                  {filteredSingleRows.length === 0 ? (
                    <tr>
                      <td colSpan={7} className="px-4 py-8 text-center text-sm text-ink-muted">
                        No rows match the current filter.
                      </td>
                    </tr>
                  ) : (
                    filteredSingleRows.map((row, idx) => {
                      const st = row.statusType || "SUCCESS";
                      const isErr = row.problemsSolved === "Error" || row.attended === "Error" || st !== "SUCCESS";
                      const solvedDisplay =
                        st === "INVALID_USER"
                          ? "Check username"
                          : st === "INCOMPLETE" || row.problemsSolved === "Incomplete"
                            ? "Incomplete"
                            : row.problemsSolved;
                      const noteText =
                        row.hint && row.note && !row.note.includes(row.hint)
                          ? `${row.note} (${row.hint})`
                          : row.note || row.hint || "";

                      return (
                        <tr
                          key={row.registerNumber}
                          className={isErr ? "bg-status-error-bg/25" : "hover:bg-elevated/40 transition-colors"}
                        >
                          <td className="px-3.5 py-2.5 font-mono text-xs text-ink-subtle tabular-nums">{idx + 1}</td>
                          <td className="px-3.5 py-2.5">
                            <code className="rounded bg-well border border-line px-2 py-0.5 font-mono text-xs text-ink tabular-nums">
                              {row.registerNumber}
                            </code>
                          </td>
                          <td className="px-3.5 py-2.5 font-medium text-ink whitespace-nowrap">{row.studentName}</td>
                          <td className="px-3.5 py-2.5 font-mono text-xs text-ink">
                            {row.handle ? row.handle : <StatusChip value="Blank" statusType="INVALID_USER" />}
                          </td>
                          <td className="px-3.5 py-2.5">
                            <StatusChip value={row.attended} statusType={st} />
                          </td>
                          <td className="px-3.5 py-2.5">
                            <StatusChip value={solvedDisplay} statusType={st} />
                          </td>
                          <td className="px-3.5 py-2.5 text-xs text-ink-muted">{noteText}</td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            )}
          </div>
        </section>
      ) : null}

      {/* Downloaded Success Note */}
      {Object.keys(downloadedTaskIds).length > 0 && platformsWithResults.some((p) => downloadedTaskIds[contestTasks[p]?.taskId]) ? (
        <div className="flex items-start gap-2.5 rounded-xl border border-status-success/30 bg-status-success-bg px-4 py-3 text-sm text-status-success-ink">
          <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Workbook exported successfully and temporary server files were deleted.</span>
        </div>
      ) : null}
    </motion.div>
  );
}
