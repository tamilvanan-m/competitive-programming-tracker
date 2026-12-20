import { useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  ChevronDown,
  ChevronUp,
  Play,
  Search,
  Trash2,
} from "lucide-react";
import { FEATURE_META, formatDdMmYyyy, getContestSelectionKey } from "../constants";
import { PlatformBadge, StatusChip } from "./StatusChip";

export function StudentPreviewView({
  preview,
  activeJobId,
  selectedPlatforms,
  selectedFeature,
  selectedContestsByPlatform = {},
  contestError,
  singleDate,
  rangeStart,
  rangeEnd,
  rankingMetric,
  rankingStartDate,
  rankingEndDate,
  startError,
  starting,
  onBack,
  onStartFetch,
  onClearSession,
}) {
  const [search, setSearch] = useState("");
  const [warningsOpen, setWarningsOpen] = useState(true);

  const students = preview?.students || [];
  const warnings = preview?.warnings || [];
  const parsedPlatforms = preview?.selectedPlatforms || [];
  const activePlatforms = selectedPlatforms.filter((p) => parsedPlatforms.includes(p));
  const tempDeleted = Boolean(preview && !activeJobId);

  const filteredStudents = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return students;
    return students.filter((s) => {
      if (s.registerNumber?.toLowerCase().includes(q)) return true;
      if (s.displayName?.toLowerCase().includes(q)) return true;
      return Object.values(s.usernames || {}).some((u) => u && String(u).toLowerCase().includes(q));
    });
  }, [students, search]);

  const flaggedCount = useMemo(
    () => students.filter((s) => s.issues && s.issues.length > 0).length,
    [students]
  );

  const totalSelectedContests = activePlatforms.reduce(
    (sum, p) => sum + (selectedContestsByPlatform[p]?.length || 0),
    0
  );
  const everyPlatformHasContest =
    activePlatforms.length > 0 &&
    activePlatforms.every((p) => (selectedContestsByPlatform[p]?.length || 0) > 0);
  const feat = FEATURE_META[selectedFeature] || FEATURE_META.contest;

  let modeSummary = "";
  if (selectedFeature === "contest") {
    modeSummary = `${totalSelectedContests} contest(s) across ${activePlatforms.length} platform(s)`;
  } else if (selectedFeature === "particular-date") {
    modeSummary = `Codeforces solved on ${singleDate || "—"} (IST)`;
  } else if (selectedFeature === "date-range") {
    modeSummary = `Codeforces solved: ${rangeStart || "—"} to ${rangeEnd || "—"} (IST)`;
  } else {
    const metricName =
      rankingMetric === "RATING"
        ? "Rating (scaled /100)"
        : rankingMetric === "SOLVED_ALL_TIME"
          ? "All-time solved"
          : `Date range solved (${rankingStartDate || "—"} to ${rankingEndDate || "—"})`;
    modeSummary = metricName;
  }

  const canStart =
    !tempDeleted &&
    !starting &&
    activePlatforms.length > 0 &&
    (selectedFeature !== "contest" || everyPlatformHasContest);

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col gap-6"
    >
      {/* Page Title */}
      <section className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-headline text-2xl sm:text-[28px] font-bold tracking-tight text-ink">
            Student Preview
          </h1>
          <p className="mt-1 text-sm text-ink-muted">
            Review parsed handles and row warnings from{" "}
            <span className="font-mono text-ink">{preview?.filename}</span> before starting the fetch.
          </p>
        </div>

        <button type="button" onClick={onClearSession} className="cp-btn-secondary py-2 text-xs">
          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Clear &amp; Delete Temp File</span>
        </button>
      </section>

      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-warning/30 bg-warning-container px-4 py-3 text-sm text-on-warning-container"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>
            <strong>Temp file deleted after export.</strong> Go back to <strong>1. Upload</strong> to re-upload your
            downloaded <code className="font-mono text-xs">.xlsx</code> before starting another fetch.
          </span>
        </div>
      ) : null}

      {/* Summary KPIs */}
      <section className="grid grid-cols-2 sm:grid-cols-4 lg:grid-cols-5 gap-3">
        <div className="cp-card p-4">
          <div className="font-mono text-2xl font-bold text-primary tabular-nums">{students.length}</div>
          <div className="mt-0.5 text-xs font-medium text-ink-muted">Unique Students</div>
        </div>
        {Object.entries(preview?.sheetCounts || {}).map(([platform, count]) => (
          <div key={platform} className="cp-card p-4 flex flex-col justify-between gap-2">
            <PlatformBadge platform={platform} />
            <div className="font-mono text-xl font-bold text-ink tabular-nums">
              {count} <span className="text-xs font-normal text-ink-subtle">rows</span>
            </div>
          </div>
        ))}
        <div className="cp-card p-4">
          <div
            className={`font-mono text-2xl font-bold tabular-nums ${
              warnings.length > 0 || flaggedCount > 0 ? "text-warning" : "text-success"
            }`}
          >
            {warnings.length > 0 ? warnings.length : flaggedCount}
          </div>
          <div className="mt-0.5 text-xs font-medium text-ink-muted">
            {warnings.length > 0 ? "Warnings" : "Flagged Rows"}
          </div>
        </div>
      </section>

      {/* Run Configuration Bar + Inline Contest Picker if needed */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <span className="rounded-full bg-primary-tint px-3 py-1 text-xs font-semibold text-on-primary-tint">
              Mode: {feat.label}
            </span>
            <span className="cp-pill">{modeSummary}</span>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            {activePlatforms.map((p) => (
              <PlatformBadge key={p} platform={p} compact />
            ))}
          </div>
        </div>

        {selectedFeature === "contest" ? (
          <div className="cp-subpanel p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-semibold text-ink">Selected Contests (sorted by start time on fetch)</span>
              <button type="button" onClick={onBack} className="text-xs font-semibold text-primary hover:underline">
                Edit selections
              </button>
            </div>

            {contestError ? (
              <p className="text-xs text-on-error-container bg-error-container rounded-lg px-3 py-2">{contestError}</p>
            ) : null}

            <div
              className={`grid grid-cols-1 gap-3 ${
                activePlatforms.length === 2 ? "md:grid-cols-2" : activePlatforms.length >= 3 ? "md:grid-cols-3" : ""
              }`}
            >
              {activePlatforms.map((platform) => {
                const list = selectedContestsByPlatform[platform] || [];
                return (
                  <div key={platform} className="rounded-xl border border-outline-variant bg-card p-3 space-y-2">
                    <div className="flex items-center justify-between gap-2">
                      <PlatformBadge platform={platform} />
                      <span className="font-mono text-[11px] font-semibold text-ink-subtle tabular-nums">
                        {list.length} selected
                      </span>
                    </div>
                    {list.length > 0 ? (
                      <div className="flex flex-wrap gap-1.5">
                        {list.map((sel) => {
                          const key = getContestSelectionKey(sel);
                          const d = formatDdMmYyyy(sel.contestDate);
                          return (
                            <span
                              key={key}
                              title={`${sel.contestTitle}${sel.startIst ? ` (${sel.startIst})` : ""}`}
                              className="inline-flex max-w-full items-center rounded-full border border-outline-variant bg-surface-low px-2.5 py-0.5 text-[11px] font-medium text-ink"
                            >
                              <span className="truncate max-w-[210px]">
                                {d ? `${d} · ${sel.contestTitle}` : sel.contestTitle}
                              </span>
                            </span>
                          );
                        })}
                      </div>
                    ) : (
                      <p className="text-xs text-warning">No contest selected — return to Upload to pick one.</p>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        ) : null}

        {startError ? (
          <div
            role="alert"
            className="flex items-start gap-2.5 rounded-xl border border-error/30 bg-error-container px-3.5 py-2.5 text-sm text-on-error-container"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{startError}</span>
          </div>
        ) : null}

        {/* Action Bar */}
        <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
          <button type="button" onClick={onBack} className="cp-btn-secondary">
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to Upload</span>
          </button>

          <button type="button" disabled={!canStart} onClick={onStartFetch} className="cp-btn-primary">
            <Play className="h-4 w-4" aria-hidden="true" />
            <span>
              {starting
                ? "Starting..."
                : selectedFeature === "ranking"
                  ? "Compute Ranking"
                  : selectedFeature === "contest"
                    ? "Start Contest Fetch"
                    : "Start Fetch"}
            </span>
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </section>

      {/* Collapsible Warnings */}
      {warnings.length > 0 ? (
        <div className="rounded-2xl border border-warning/30 bg-warning-container text-on-warning-container">
          <button
            type="button"
            aria-expanded={warningsOpen}
            onClick={() => setWarningsOpen((v) => !v)}
            className="flex w-full items-center justify-between gap-2 px-5 py-3.5 text-left text-sm font-semibold"
          >
            <span className="flex items-center gap-2">
              <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Warnings Found ({warnings.length})</span>
            </span>
            {warningsOpen ? (
              <ChevronUp className="h-4 w-4 shrink-0" aria-hidden="true" />
            ) : (
              <ChevronDown className="h-4 w-4 shrink-0" aria-hidden="true" />
            )}
          </button>
          {warningsOpen ? (
            <ul className="border-t border-warning/20 px-9 py-3 list-disc space-y-1 text-xs">
              {warnings.map((w, idx) => (
                <li key={idx}>{w}</li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}

      {/* Student Preview Table */}
      <section className="cp-card space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="relative w-full max-w-sm">
            <Search
              className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle"
              aria-hidden="true"
            />
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search name, register number, or handle..."
              aria-label="Search students"
              className="cp-input w-full pl-9"
            />
          </div>
          <span className="font-mono text-xs text-ink-muted tabular-nums">
            Showing {filteredStudents.length} of {students.length}
          </span>
        </div>

        <div className="overflow-x-auto rounded-xl border border-outline-variant">
          <table className="w-full border-collapse text-left text-sm">
            <thead>
              <tr className="border-b border-outline-variant bg-surface-low text-xs font-semibold uppercase tracking-wide text-ink-muted">
                <th className="px-4 py-3 w-12">#</th>
                <th className="px-4 py-3">Register Number</th>
                <th className="px-4 py-3">Student Name</th>
                {parsedPlatforms.map((platform) => (
                  <th key={platform} className="px-4 py-3">
                    {platform}
                  </th>
                ))}
                <th className="px-4 py-3">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/60">
              {filteredStudents.length === 0 ? (
                <tr>
                  <td
                    colSpan={4 + parsedPlatforms.length}
                    className="px-4 py-10 text-center text-sm text-ink-muted"
                  >
                    No students match &ldquo;{search}&rdquo;.
                  </td>
                </tr>
              ) : (
                filteredStudents.map((student, idx) => {
                  const hasIssues = student.issues && student.issues.length > 0;
                  return (
                    <tr
                      key={student.registerNumber}
                      className={
                        hasIssues ? "bg-warning-container/40" : "hover:bg-surface-low/60 transition-colors"
                      }
                    >
                      <td className="px-4 py-3 font-mono text-xs text-ink-subtle tabular-nums">{idx + 1}</td>
                      <td className="px-4 py-3">
                        <code className="rounded-md border border-outline-variant bg-surface-low px-2 py-0.5 font-mono text-xs font-medium text-ink tabular-nums">
                          {student.registerNumber}
                        </code>
                      </td>
                      <td className="px-4 py-3 font-medium text-ink whitespace-nowrap">{student.displayName}</td>
                      {parsedPlatforms.map((platform) => {
                        const hasKey = Object.prototype.hasOwnProperty.call(student.usernames || {}, platform);
                        const uname = hasKey ? student.usernames[platform] : null;
                        if (!hasKey) {
                          return (
                            <td key={platform} className="px-4 py-3">
                              <StatusChip value="Not in sheet" />
                            </td>
                          );
                        }
                        if (!uname) {
                          return (
                            <td key={platform} className="px-4 py-3">
                              <StatusChip value="Check username" statusType="INVALID_USER" />
                            </td>
                          );
                        }
                        return (
                          <td key={platform} className="px-4 py-3 font-mono text-xs text-ink">
                            {uname}
                          </td>
                        );
                      })}
                      <td className="px-4 py-3">
                        {hasIssues ? (
                          <span className="inline-flex items-center rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container">
                            {student.issues.join("; ")}
                          </span>
                        ) : (
                          <StatusChip value="Ready" />
                        )}
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>
    </motion.div>
  );
}
