import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import { AlertCircle, CheckCircle2, Download, RefreshCw, Search, Trophy } from "lucide-react";
import { downloadBlob, fetchJson, lookupContests, postJson } from "../api";
import { ProgressCard } from "./ProgressCard";
import { StatusChip } from "./StatusChip";

const CF_MODES = [
  { id: "CONTEST", label: "Contest Attendance" },
  { id: "DATE", label: "Particular Date (IST)" },
  { id: "RANGE", label: "Date Range (IST)" },
];

export function PlatformFetchCard({ platform, jobId, filename, onTempDeleted }) {
  const supportsDateModes = platform === "Codeforces";
  const [mode, setMode] = useState("CONTEST");
  const [contestDate, setContestDate] = useState("");
  const [contests, setContests] = useState([]);
  const [selectedContestVal, setSelectedContestVal] = useState("");
  const [searchingContests, setSearchingContests] = useState(false);

  const [singleDate, setSingleDate] = useState("");
  const [rangeStart, setRangeStart] = useState("");
  const [rangeEnd, setRangeEnd] = useState("");

  const [error, setError] = useState("");
  const [downloadSuccess, setDownloadSuccess] = useState("");
  const [task, setTask] = useState(null);
  const [running, setRunning] = useState(false);
  const [downloading, setDownloading] = useState(false);

  const pollTimerRef = useRef(null);

  useEffect(() => {
    stopPolling();
    setMode("CONTEST");
    setContestDate("");
    setContests([]);
    setSelectedContestVal("");
    setSingleDate("");
    setRangeStart("");
    setRangeEnd("");
    setError("");
    setDownloadSuccess("");
    setTask(null);
    setRunning(false);
    setDownloading(false);
    return () => stopPolling();
  }, [jobId, platform]);

  function stopPolling() {
    if (pollTimerRef.current) {
      clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
  }

  async function handleFindContests() {
    setError("");
    setDownloadSuccess("");
    setContests([]);
    setSelectedContestVal("");

    if (!contestDate) {
      setError("Please pick a contest date first.");
      return;
    }
    setSearchingContests(true);
    try {
      const list = await lookupContests(platform, contestDate);
      if (list.length === 0) {
        setError(`No ${platform} contests started on ${contestDate} (IST).`);
        return;
      }
      setContests(list);
      const firstVal =
        platform === "Codeforces"
          ? String(list[0].id)
          : platform === "LeetCode"
            ? list[0].titleSlug
            : list[0].code;
      setSelectedContestVal(firstVal);
    } catch (err) {
      setError(err.message);
    } finally {
      setSearchingContests(false);
    }
  }

  async function startTask(url, payload = {}) {
    setError("");
    setDownloadSuccess("");
    if (!jobId) {
      setError("Upload session expired or cleared. Please upload an .xlsx file first.");
      return;
    }

    stopPolling();
    setRunning(true);
    try {
      const started = await postJson(url, payload);
      setTask(started);
      pollProgress(started.taskId);
    } catch (err) {
      setRunning(false);
      setError(err.message);
    }
  }

  async function pollProgress(taskId) {
    try {
      const snapshot = await fetchJson(`/api/progress/${encodeURIComponent(taskId)}`);
      setTask(snapshot);
      if (snapshot.status === "COMPLETED") {
        setRunning(false);
        return;
      }
      if (snapshot.status === "FAILED") {
        setRunning(false);
        setError(snapshot.errorMessage || "Task failed.");
        return;
      }
      pollTimerRef.current = setTimeout(() => pollProgress(taskId), 650);
    } catch (err) {
      setRunning(false);
      setError(err.message);
    }
  }

  function handleFetchContest() {
    const selected = contests.find((c) => {
      const key = platform === "Codeforces" ? String(c.id) : platform === "LeetCode" ? c.titleSlug : c.code;
      return key === selectedContestVal;
    });
    if (!selected) {
      setError(`Please select a ${platform} contest.`);
      return;
    }

    if (platform === "Codeforces") {
      startTask(`/api/jobs/${encodeURIComponent(jobId)}/codeforces/contest`, {
        contestId: selected.id,
        contestName: selected.name,
        contestDate,
      });
    } else if (platform === "LeetCode") {
      startTask(`/api/jobs/${encodeURIComponent(jobId)}/leetcode/contest`, {
        titleSlug: selected.titleSlug,
        contestTitle: selected.title,
        contestDate,
        startTimeSeconds: selected.startTimeSeconds || 0,
      });
    } else {
      startTask(`/api/jobs/${encodeURIComponent(jobId)}/codechef/contest`, {
        contestCode: selected.code,
        contestName: selected.name,
        contestDate,
      });
    }
  }

  function handleFetchSingleDate() {
    if (!singleDate) {
      setError("Please pick an IST date.");
      return;
    }
    startTask(`/api/jobs/${encodeURIComponent(jobId)}/codeforces/date-range`, {
      startDate: singleDate,
      endDate: singleDate,
    });
  }

  function handleFetchRange() {
    if (!rangeStart || !rangeEnd) {
      setError("Please pick both From and To IST dates.");
      return;
    }
    if (rangeEnd < rangeStart) {
      setError("To Date cannot be earlier than From Date.");
      return;
    }
    startTask(`/api/jobs/${encodeURIComponent(jobId)}/codeforces/date-range`, {
      startDate: rangeStart,
      endDate: rangeEnd,
    });
  }

  function handleRetryFailed() {
    if (!task?.taskId) return;
    startTask(`/api/jobs/${encodeURIComponent(jobId)}/retry/${encodeURIComponent(task.taskId)}`, {});
  }

  async function handleDownload() {
    if (!jobId || !task?.taskId) {
      setError("Upload session expired or already deleted. Please upload your .xlsx file again.");
      return;
    }
    setError("");
    setDownloading(true);
    try {
      const url = `/api/jobs/${encodeURIComponent(jobId)}/download/${encodeURIComponent(task.taskId)}?filename=${encodeURIComponent(filename || "")}`;
      await downloadBlob(url, "cp_tracker_updated.xlsx");
      setDownloadSuccess("Downloaded! Your temporary file was deleted from the server. Re-upload the downloaded file to append another column.");
      onTempDeleted();
    } catch (err) {
      setError(err.message);
    } finally {
      setDownloading(false);
    }
  }

  const results = task?.results || [];
  const isCompleted = task?.status === "COMPLETED";
  const isContestResult = task?.featureType === "CONTEST";
  const errorCount = results.filter((r) => r.problemsSolved === "Error" || r.attended === "Error").length;
  const retryableCount =
    typeof task?.retryableCount === "number"
      ? task.retryableCount
      : results.filter((r) => r.statusType === "BLOCKED" || r.statusType === "TEMP_ERROR").length;
  const yesCount = results.filter((r) => r.attended === "Yes").length;
  const noCount = results.filter((r) => r.attended === "No").length;
  const incCount = results.filter((r) => r.attended === "Incomplete" || r.problemsSolved === "Incomplete").length;
  const total = task?.total || 0;
  const completed = task?.completed || 0;
  const blocked = task?.blockedCount || 0;
  const done = Math.max(0, completed - blocked);
  const remaining = Math.max(0, total - completed);

  const hintText =
    platform === "Codeforces"
      ? "Fetch live official contest attendance, or count unique solved problems on a single IST date / date range."
      : platform === "LeetCode"
        ? "Pick an IST date to check LeetCode Weekly / Biweekly contest participation (uses 20-submission fallback for recent contests)."
        : "Pick an IST date to check past CodeChef Starters / rated contests (paced politely at 2.5s + jitter with backoff on blocks).";

  return (
    <motion.section
      initial={{ opacity: 0, y: 10 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
      className="cp-card"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <Trophy className="h-5 w-5 text-brand" />
            <h2 className="font-display text-lg font-semibold text-ink">{platform} Check (IST)</h2>
          </div>
          <p className="mt-1 text-sm text-ink-muted">{hintText}</p>
        </div>
      </div>

      {supportsDateModes ? (
        <div className="mt-4 inline-flex flex-wrap gap-1.5 rounded-xl bg-surface-low p-1">
          {CF_MODES.map((m) => (
            <button
              key={m.id}
              type="button"
              onClick={() => {
                setMode(m.id);
                setError("");
              }}
              className={`relative rounded-lg px-3.5 py-1.5 text-xs font-semibold transition duration-150 ${
                mode === m.id ? "text-white" : "text-ink-muted hover:text-ink"
              }`}
            >
              {mode === m.id ? (
                <motion.span
                  layoutId={`cf-mode-pill`}
                  transition={{ duration: 0.16, ease: "easeOut" }}
                  className="absolute inset-0 rounded-lg bg-brand shadow-sm"
                />
              ) : null}
              <span className="relative z-10">{m.label}</span>
            </button>
          ))}
        </div>
      ) : null}

      {error ? (
        <div className="mt-4 flex items-start gap-2.5 rounded-xl border border-status-error/30 bg-status-error-bg px-4 py-3 text-sm text-status-error-ink">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
          <span>{error}</span>
        </div>
      ) : null}

      <div className="mt-4">
        {mode === "CONTEST" ? (
          <div className="space-y-3">
            <div className="flex flex-wrap items-end gap-3">
              <div>
                <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                  Contest Date (IST)
                </label>
                <input
                  type="date"
                  value={contestDate}
                  onChange={(e) => setContestDate(e.target.value)}
                  className="cp-input"
                />
              </div>
              <button
                type="button"
                disabled={searchingContests || running}
                onClick={handleFindContests}
                className="cp-btn-secondary"
              >
                <Search className="h-4 w-4" />
                {searchingContests ? "Searching..." : "Find Contests"}
              </button>
            </div>

            <AnimatePresence>
              {contests.length > 0 ? (
                <motion.div
                  initial={{ opacity: 0, height: 0 }}
                  animate={{ opacity: 1, height: "auto" }}
                  exit={{ opacity: 0, height: 0 }}
                  className="flex flex-wrap items-end gap-3 pt-1"
                >
                  <div className="min-w-[260px] flex-1">
                    <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                      Select Contest
                    </label>
                    <select
                      value={selectedContestVal}
                      onChange={(e) => setSelectedContestVal(e.target.value)}
                      className="cp-input w-full"
                    >
                      {contests.map((c) => {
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
                  </div>
                  <button
                    type="button"
                    disabled={running}
                    onClick={handleFetchContest}
                    className="cp-btn-primary"
                  >
                    Fetch Attendance &amp; Solved Count
                  </button>
                </motion.div>
              ) : null}
            </AnimatePresence>
          </div>
        ) : null}

        {mode === "DATE" ? (
          <div className="flex flex-wrap items-end gap-3">
            <div>
              <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                Particular Date (IST)
              </label>
              <input
                type="date"
                value={singleDate}
                onChange={(e) => setSingleDate(e.target.value)}
                className="cp-input"
              />
            </div>
            <button type="button" disabled={running} onClick={handleFetchSingleDate} className="cp-btn-primary">
              Fetch Solved Count
            </button>
          </div>
        ) : null}

        {mode === "RANGE" ? (
          <div className="flex flex-wrap items-end gap-3">
            <div>
              <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                From Date (IST)
              </label>
              <input
                type="date"
                value={rangeStart}
                onChange={(e) => setRangeStart(e.target.value)}
                className="cp-input"
              />
            </div>
            <div>
              <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                To Date (IST)
              </label>
              <input
                type="date"
                value={rangeEnd}
                onChange={(e) => setRangeEnd(e.target.value)}
                className="cp-input"
              />
            </div>
            <button type="button" disabled={running} onClick={handleFetchRange} className="cp-btn-primary">
              Fetch Range Solved Count
            </button>
          </div>
        ) : null}
      </div>

      {task && (running || isCompleted) ? (
        <div className="mt-4">
          <ProgressCard
            title={`${platform} Fetch`}
            status={task.status}
            doneCount={done}
            blockedCount={blocked}
            remainingCount={remaining}
            total={total}
            detail={running ? task.currentStudent : "Completed"}
          />
        </div>
      ) : null}

      {isCompleted ? (
        <motion.div
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          transition={{ duration: 0.2 }}
          className="mt-5 space-y-4"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap gap-2">
              <span className="cp-pill">
                {isContestResult ? "Contest" : "Period"}: <strong className="text-ink">{task.contestName}</strong>
              </span>
              {isContestResult ? (
                <>
                  <span className="cp-pill">
                    Yes: <strong className="font-mono text-status-success tabular-nums">{yesCount}</strong>
                  </span>
                  <span className="cp-pill">
                    No: <strong className="font-mono text-ink tabular-nums">{noCount}</strong>
                  </span>
                </>
              ) : (
                <span className="cp-pill">
                  Checked: <strong className="font-mono text-ink tabular-nums">{results.length - errorCount}</strong>
                </span>
              )}
              {incCount > 0 ? (
                <span className="cp-pill">
                  Incomplete: <strong className="font-mono text-status-warning tabular-nums">{incCount}</strong>
                </span>
              ) : null}
              {blocked > 0 ? (
                <span className="cp-pill">
                  Blocked: <strong className="font-mono text-status-warning tabular-nums">{blocked}</strong>
                </span>
              ) : null}
              <span className="cp-pill">
                Retryable: <strong className="font-mono text-ink tabular-nums">{retryableCount}</strong>
              </span>
              <span className="cp-pill">
                Errors: <strong className="font-mono text-status-error tabular-nums">{errorCount}</strong>
              </span>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={running || retryableCount === 0}
                onClick={handleRetryFailed}
                title={
                  retryableCount === 0
                    ? "Only blocked or temporary failures can be retried; invalid usernames must be checked in Excel."
                    : "Re-run blocked or temporary failures only"
                }
                className="cp-btn-secondary"
              >
                <RefreshCw className={`h-4 w-4 ${running ? "animate-spin" : ""}`} />
                Retry Failed Only ({retryableCount})
              </button>
              <button
                type="button"
                disabled={downloading || Boolean(downloadSuccess)}
                onClick={handleDownload}
                className="cp-btn-success"
              >
                <Download className="h-4 w-4" />
                {downloading ? "Preparing .xlsx..." : downloadSuccess ? "Downloaded & Temp Deleted" : "Download Updated .xlsx"}
              </button>
            </div>
          </div>

          {downloadSuccess ? (
            <div className="flex items-start gap-2.5 rounded-xl border border-status-success/30 bg-status-success-bg px-4 py-3 text-sm text-status-success-ink">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" />
              <span>{downloadSuccess}</span>
            </div>
          ) : null}

          <div className="overflow-x-auto rounded-xl border border-outline-variant/60">
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-outline-variant/60 bg-surface-low text-xs font-semibold uppercase tracking-wide text-ink-muted">
                  <th className="px-3.5 py-2.5">#</th>
                  <th className="px-3.5 py-2.5">Register Number</th>
                  <th className="px-3.5 py-2.5">Student Name</th>
                  <th className="px-3.5 py-2.5">{platform} Handle</th>
                  {isContestResult ? <th className="px-3.5 py-2.5">Attended</th> : null}
                  <th className="px-3.5 py-2.5">Problems Solved</th>
                  <th className="px-3.5 py-2.5">Notes</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/40">
                {results.map((row, idx) => {
                  const statusType = row.statusType || "SUCCESS";
                  const isErr =
                    row.problemsSolved === "Error" || row.attended === "Error" || statusType !== "SUCCESS";
                  const solvedDisplay =
                    statusType === "INVALID_USER"
                      ? "Check username"
                      : statusType === "INCOMPLETE" || row.problemsSolved === "Incomplete"
                        ? "Incomplete"
                        : row.problemsSolved;
                  const noteText =
                    row.hint && row.note && !row.note.includes(row.hint)
                      ? `${row.note} (${row.hint})`
                      : row.note || row.hint || "";

                  return (
                    <tr
                      key={row.registerNumber}
                      className={isErr ? "bg-status-error-bg/35" : "hover:bg-surface-low/50"}
                    >
                      <td className="px-3.5 py-2.5 font-mono text-xs text-ink-muted tabular-nums">{idx + 1}</td>
                      <td className="px-3.5 py-2.5">
                        <code className="rounded bg-surface-mid px-2 py-0.5 font-mono text-xs font-medium text-ink tabular-nums">
                          {row.registerNumber}
                        </code>
                      </td>
                      <td className="px-3.5 py-2.5 font-medium text-ink">{row.studentName}</td>
                      <td className="px-3.5 py-2.5 font-mono text-xs text-ink">
                        {row.handle ? row.handle : <StatusChip value="Blank" statusType="INVALID_USER" />}
                      </td>
                      {isContestResult ? (
                        <td className="px-3.5 py-2.5">
                          <StatusChip value={row.attended} statusType={statusType} />
                        </td>
                      ) : null}
                      <td className="px-3.5 py-2.5">
                        <StatusChip value={solvedDisplay} statusType={statusType} />
                      </td>
                      <td className="px-3.5 py-2.5 text-xs text-ink-muted">{noteText}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </motion.div>
      ) : null}
    </motion.section>
  );
}
