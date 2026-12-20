import { useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  Calendar,
  CalendarRange,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Download,
  Play,
  RefreshCw,
  Search,
  UploadCloud,
} from "lucide-react";
import { classifyRowFilter, getTodayIst, shiftDateStr } from "../constants";
import { ProgressCard } from "./ProgressCard";
import { PlatformDot, ScoreBar, StatusChip } from "./StatusChip";

const FILTER_CHIPS = [
  { id: "all", label: "All" },
  { id: "success", label: "Success" },
  { id: "blocked", label: "Blocked" },
  { id: "check", label: "Check username" },
  { id: "incomplete", label: "Incomplete" },
];

export function DateSolvedView({
  mode, // "DATE" | "RANGE"
  preview,
  activeJobId,
  selectedPlatforms,
  unparsedSelected,
  hasFileInMemory,
  reparsing,
  onReparse,
  onEnableCodeforces,
  onGoToStudents,
  singleDate,
  setSingleDate,
  rangeStart,
  setRangeStart,
  rangeEnd,
  setRangeEnd,
  task,
  running,
  error,
  downloaded,
  downloading,
  onStartFetch,
  onRetry,
  onDownload,
}) {
  const [filter, setFilter] = useState("all");
  const [search, setSearch] = useState("");

  const isDate = mode === "DATE";
  const viewTitle = isDate ? "Particular Date" : "Date Range";
  const hasCF = selectedPlatforms.includes("Codeforces");
  const skippedOthers = selectedPlatforms.filter((p) => p !== "Codeforces");
  const todayIst = getTodayIst();
  const tempDeleted = Boolean(preview && !activeJobId);

  const results = task?.results || [];
  const isCompleted = task?.status === "COMPLETED";

  const maxSolved = useMemo(() => {
    let max = 0;
    results.forEach((r) => {
      if (r.statusType === "SUCCESS") {
        const n = Number(r.problemsSolved);
        if (Number.isFinite(n) && n > max) max = n;
      }
    });
    return max;
  }, [results]);

  const kpis = useMemo(() => {
    let checked = 0;
    let solvers = 0;
    let totalSolves = 0;
    let flagged = 0;
    results.forEach((r) => {
      const st = r.statusType || "SUCCESS";
      if (st !== "SUCCESS" || r.problemsSolved === "Error" || r.problemsSolved === "Incomplete") {
        flagged += 1;
      } else {
        checked += 1;
        const n = Number(r.problemsSolved);
        if (Number.isFinite(n)) {
          totalSolves += n;
          if (n > 0) solvers += 1;
        }
      }
    });
    return { checked, solvers, totalSolves, flagged };
  }, [results]);

  const filterCounts = useMemo(() => {
    const counts = { all: 0, success: 0, blocked: 0, check: 0, incomplete: 0 };
    results.forEach((r) => {
      counts.all += 1;
      counts[classifyRowFilter(r)] += 1;
    });
    return counts;
  }, [results]);

  const filteredRows = useMemo(() => {
    const q = search.trim().toLowerCase();
    return results.filter((row) => {
      if (filter !== "all" && classifyRowFilter(row) !== filter) return false;
      if (!q) return true;
      return (
        row.registerNumber?.toLowerCase().includes(q) ||
        row.studentName?.toLowerCase().includes(q) ||
        row.handle?.toLowerCase().includes(q)
      );
    });
  }, [results, filter, search]);

  if (!hasCF) {
    return (
      <section className="cp-card flex flex-col items-center justify-center py-14 text-center">
        <div className="flex h-12 w-12 items-center justify-center rounded-xl border border-line bg-well text-ink-subtle">
          {isDate ? <Calendar className="h-6 w-6" aria-hidden="true" /> : <CalendarRange className="h-6 w-6" aria-hidden="true" />}
        </div>
        <h2 className="mt-4 font-display text-lg font-semibold text-ink">
          {viewTitle} is off for this selection
        </h2>
        <p className="mt-1 max-w-md text-sm text-ink-muted">
          Unique solved counts by IST calendar date are supported on Codeforces only (LeetCode and CodeChef do not expose full submission history APIs).
        </p>
        <button type="button" onClick={onEnableCodeforces} className="cp-btn-lime mt-5">
          <span>Enable Codeforces</span>
        </button>
      </section>
    );
  }

  if (!preview) {
    return (
      <section className="cp-card flex flex-col items-center justify-center py-14 text-center">
        <div className="flex h-12 w-12 items-center justify-center rounded-xl border border-line bg-well text-ink-subtle">
          {isDate ? <Calendar className="h-6 w-6" aria-hidden="true" /> : <CalendarRange className="h-6 w-6" aria-hidden="true" />}
        </div>
        <h2 className="mt-4 font-display text-lg font-semibold text-ink">No workbook loaded yet</h2>
        <p className="mt-1 max-w-md text-sm text-ink-muted">
          Upload a student roster containing Codeforces handles on the Students tab first.
        </p>
        <button type="button" onClick={onGoToStudents} className="cp-btn-lime mt-5">
          <UploadCloud className="h-4 w-4" aria-hidden="true" />
          <span>Go to Students</span>
        </button>
      </section>
    );
  }

  if (unparsedSelected.includes("Codeforces")) {
    return (
      <section className="cp-card flex flex-col items-center justify-center py-14 text-center">
        <div className="flex h-12 w-12 items-center justify-center rounded-xl border border-status-warning/30 bg-status-warning-bg text-status-warning-ink">
          <AlertTriangle className="h-6 w-6" aria-hidden="true" />
        </div>
        <h2 className="mt-4 font-display text-lg font-semibold text-ink">Codeforces sheet not parsed yet</h2>
        <p className="mt-1 max-w-md text-sm text-ink-muted">
          Re-parse the uploaded workbook with Codeforces included before fetching {viewTitle.toLowerCase()} solved counts.
        </p>
        {hasFileInMemory ? (
          <button type="button" disabled={reparsing} onClick={onReparse} className="cp-btn-lime mt-5">
            <RefreshCw className={`h-4 w-4 ${reparsing ? "animate-spin" : ""}`} aria-hidden="true" />
            <span>{reparsing ? "Re-parsing..." : "Parse Codeforces"}</span>
          </button>
        ) : (
          <button type="button" onClick={onGoToStudents} className="cp-btn-lime mt-5">
            <span>Re-upload on Students</span>
          </button>
        )}
      </section>
    );
  }

  const total = task?.total || 0;
  const completed = task?.completed || 0;
  const blocked = task?.blockedCount || 0;
  const done = Math.max(0, completed - blocked);
  const remaining = Math.max(0, total - completed);
  const retryableCount =
    typeof task?.retryableCount === "number"
      ? task.retryableCount
      : results.filter((r) => r.statusType === "BLOCKED" || r.statusType === "TEMP_ERROR").length;

  function applyRangePreset(days) {
    const end = getTodayIst();
    const start = shiftDateStr(end, -(days - 1));
    setRangeStart(start);
    setRangeEnd(end);
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="space-y-5"
    >
      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Temp file was deleted after export. Re-upload your downloaded workbook to run new fetches or exports.</span>
        </div>
      ) : null}

      {/* Controls Card */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="font-display text-lg font-semibold text-ink">
                {isDate ? "Particular Date Solved (IST)" : "Date Range Solved (IST)"}
              </h2>
              <span className="inline-flex items-center gap-1.5 rounded-full border border-cf/35 bg-cf/15 px-2.5 py-0.5 text-[11px] font-semibold text-cf">
                <PlatformDot platform="Codeforces" />
                <span>
                  {skippedOthers.length > 0
                    ? `Codeforces only · skips ${skippedOthers.join(" / ")}`
                    : "Codeforces only"}
                </span>
              </span>
            </div>
            <p className="mt-1 text-xs text-ink-muted sm:text-sm">
              {isDate
                ? "Counts unique Codeforces problems solved (OK verdict) during a single IST calendar day."
                : "Counts unique Codeforces problems solved (OK verdict) across the inclusive IST date window."}
            </p>
          </div>
        </div>

        {isDate ? (
          <div className="flex flex-wrap items-end gap-3">
            <div>
              <label
                htmlFor="cf-single-date"
                className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
              >
                Date (IST)
              </label>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  title="Previous day"
                  aria-label="Previous day"
                  onClick={() => setSingleDate(shiftDateStr(singleDate || todayIst, -1))}
                  className="cp-btn-secondary px-2 py-2"
                >
                  <ChevronLeft className="h-4 w-4" aria-hidden="true" />
                </button>
                <input
                  id="cf-single-date"
                  type="date"
                  value={singleDate}
                  max={todayIst}
                  onChange={(e) => setSingleDate(e.target.value)}
                  className="cp-input"
                />
                <button
                  type="button"
                  title="Next day"
                  aria-label="Next day"
                  disabled={!singleDate || singleDate >= todayIst}
                  onClick={() => {
                    const next = shiftDateStr(singleDate, 1);
                    setSingleDate(next > todayIst ? todayIst : next);
                  }}
                  className="cp-btn-secondary px-2 py-2"
                >
                  <ChevronRight className="h-4 w-4" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  onClick={() => setSingleDate(todayIst)}
                  className="cp-btn-secondary px-3 py-2 text-xs"
                >
                  Today
                </button>
              </div>
            </div>

            <button
              type="button"
              disabled={running || tempDeleted}
              onClick={onStartFetch}
              className="cp-btn-lime"
            >
              <Play className="h-4 w-4" aria-hidden="true" />
              <span>{running ? "Fetching..." : "Fetch Solved Count"}</span>
            </button>
          </div>
        ) : (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">Quick Presets:</span>
              {[7, 30, 90].map((days) => (
                <button
                  key={days}
                  type="button"
                  onClick={() => applyRangePreset(days)}
                  className="rounded-full border border-line-strong bg-well px-3 py-1 text-xs font-medium text-ink-muted transition hover:bg-elevated hover:text-ink"
                >
                  Last {days} days
                </button>
              ))}
            </div>

            <div className="flex flex-wrap items-end gap-3">
              <div>
                <label
                  htmlFor="cf-range-start"
                  className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
                >
                  From (IST)
                </label>
                <input
                  id="cf-range-start"
                  type="date"
                  value={rangeStart}
                  max={todayIst}
                  onChange={(e) => setRangeStart(e.target.value)}
                  className="cp-input"
                />
              </div>

              <div>
                <label
                  htmlFor="cf-range-end"
                  className="mb-1.5 block text-[11px] font-semibold uppercase tracking-wider text-ink-subtle"
                >
                  To (IST)
                </label>
                <input
                  id="cf-range-end"
                  type="date"
                  value={rangeEnd}
                  max={todayIst}
                  onChange={(e) => setRangeEnd(e.target.value)}
                  className="cp-input"
                />
              </div>

              <button
                type="button"
                disabled={running || tempDeleted}
                onClick={onStartFetch}
                className="cp-btn-lime"
              >
                <Play className="h-4 w-4" aria-hidden="true" />
                <span>{running ? "Fetching..." : "Fetch Range Solved"}</span>
              </button>
            </div>
          </div>
        )}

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

      {/* Progress Card */}
      {task ? (
        <ProgressCard
          platform="Codeforces"
          title={`Codeforces · ${task.contestName || viewTitle}`}
          status={task.status}
          doneCount={done}
          blockedCount={blocked}
          remainingCount={remaining}
          total={total}
          detail={running ? task.currentStudent : task.status === "FAILED" ? task.errorMessage || "Failed" : "Finished"}
          retryableCount={retryableCount}
          retrying={running}
          onRetry={onRetry}
        />
      ) : null}

      {/* Completed Results */}
      {isCompleted ? (
        <section className="cp-card space-y-4">
          {/* KPIs */}
          <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
            <div className="cp-well px-3.5 py-2.5">
              <div className="font-mono text-xl font-bold text-ink tabular-nums">{kpis.checked}</div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">Students Checked</div>
            </div>
            <div className="cp-well px-3.5 py-2.5">
              <div className="font-mono text-xl font-bold text-lime-text tabular-nums">{kpis.solvers}</div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">Students Who Solved</div>
            </div>
            <div className="cp-well px-3.5 py-2.5">
              <div className="font-mono text-xl font-bold text-cf tabular-nums">{kpis.totalSolves}</div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">Total Unique Solves</div>
            </div>
            <div className="cp-well px-3.5 py-2.5">
              <div
                className={`font-mono text-xl font-bold tabular-nums ${
                  kpis.flagged > 0 ? "text-status-warning" : "text-ink"
                }`}
              >
                {kpis.flagged}
              </div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">Incomplete / Errors</div>
            </div>
          </div>

          {/* Actions + Search */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={running || tempDeleted || retryableCount === 0}
                onClick={onRetry}
                className="cp-btn-secondary px-3.5 py-1.5 text-xs"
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
                  {downloading ? "Preparing .xlsx..." : downloaded ? "Downloaded & Deleted" : "Download Updated .xlsx"}
                </span>
              </button>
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
                aria-label="Search solved results"
                className="cp-input w-full py-1.5 pl-8 text-xs"
              />
            </div>
          </div>

          <p className="text-[11px] text-ink-subtle">
            Note: Downloading appends this column into the first empty column of the Codeforces sheet and immediately deletes the server&apos;s temporary file.
          </p>

          {downloaded ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-status-success/30 bg-status-success-bg px-3.5 py-2.5 text-xs text-status-success-ink">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Downloaded! Temporary file deleted from server. Re-upload the downloaded workbook to append another column.</span>
            </div>
          ) : null}

          {/* Filter Chips */}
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
                  <span className="font-mono text-[11px] opacity-80 tabular-nums">{filterCounts[chip.id]}</span>
                </button>
              );
            })}
          </div>

          {/* Results Table */}
          <div className="overflow-x-auto rounded-lg border border-line">
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-line bg-well text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
                  <th className="px-3.5 py-2.5 w-12">#</th>
                  <th className="px-3.5 py-2.5">Register Number</th>
                  <th className="px-3.5 py-2.5">Student Name</th>
                  <th className="px-3.5 py-2.5">Codeforces Handle</th>
                  <th className="px-3.5 py-2.5">Problems Solved</th>
                  <th className="px-3.5 py-2.5">Notes</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line/70">
                {filteredRows.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-8 text-center text-sm text-ink-muted">
                      No rows match the current filter.
                    </td>
                  </tr>
                ) : (
                  filteredRows.map((row, idx) => {
                    const st = row.statusType || "SUCCESS";
                    const isErr = row.problemsSolved === "Error" || st !== "SUCCESS";
                    const numeric = st === "SUCCESS" ? Number(row.problemsSolved) : NaN;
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
                          {Number.isFinite(numeric) ? (
                            <div className="flex items-center gap-3">
                              <span className="w-8 font-mono text-sm font-bold text-ink tabular-nums">{numeric}</span>
                              <ScoreBar value={numeric} max={maxSolved || 1} colorClass="bg-cf" />
                            </div>
                          ) : (
                            <StatusChip value={solvedDisplay} statusType={st} />
                          )}
                        </td>
                        <td className="px-3.5 py-2.5 text-xs text-ink-muted">{noteText}</td>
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
