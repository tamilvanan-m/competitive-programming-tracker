import { useEffect, useRef, useState } from "react";
import { motion } from "framer-motion";
import { AlertCircle, AlertTriangle, Award, CheckCircle2, Download, Play, RefreshCw } from "lucide-react";
import { downloadBlob, fetchJson, postJson } from "../api";
import { ProgressCard } from "./ProgressCard";
import { RankBadge, StatusChip } from "./StatusChip";

export function RankingCard({ jobId, filename, availablePlatforms, onTempDeleted }) {
  const [selectedPlatforms, setSelectedPlatforms] = useState(availablePlatforms);
  const [metric, setMetric] = useState("RATING");
  const [startDate, setStartDate] = useState("");
  const [endDate, setEndDate] = useState("");

  const [error, setError] = useState("");
  const [downloadSuccess, setDownloadSuccess] = useState("");
  const [task, setTask] = useState(null);
  const [running, setRunning] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [activeTab, setActiveTab] = useState("COMBINED");

  const pollTimerRef = useRef(null);

  useEffect(() => {
    stopPolling();
    setSelectedPlatforms(availablePlatforms);
    setMetric("RATING");
    setStartDate("");
    setEndDate("");
    setError("");
    setDownloadSuccess("");
    setTask(null);
    setRunning(false);
    setDownloading(false);
    setActiveTab("COMBINED");
    return () => stopPolling();
  }, [jobId, availablePlatforms.join(",")]);

  function stopPolling() {
    if (pollTimerRef.current) {
      clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
  }

  function togglePlatform(platform) {
    setError("");
    setSelectedPlatforms((prev) =>
      prev.includes(platform) ? prev.filter((p) => p !== platform) : [...prev, platform]
    );
  }

  async function startRanking() {
    setError("");
    setDownloadSuccess("");
    if (!jobId) {
      setError("Please upload an .xlsx file first.");
      return;
    }
    if (selectedPlatforms.length === 0) {
      setError("Please select at least one platform to rank.");
      return;
    }
    if (metric === "SOLVED_DATE_RANGE") {
      if (selectedPlatforms.length !== 1 || selectedPlatforms[0] !== "Codeforces") {
        setError("Date Range solved ranking is only supported for Codeforces. Uncheck other platforms or choose Rating / All-time Solved.");
        return;
      }
      if (!startDate || !endDate) {
        setError("Please pick both From and To IST dates.");
        return;
      }
      if (endDate < startDate) {
        setError("To Date cannot be earlier than From Date.");
        return;
      }
    }

    stopPolling();
    setRunning(true);
    try {
      const started = await postJson(`/api/jobs/${encodeURIComponent(jobId)}/ranking`, {
        platforms: selectedPlatforms,
        metric,
        startDate,
        endDate,
      });
      setTask(started);
      pollProgress(started.taskId);
    } catch (err) {
      setRunning(false);
      setError(err.message);
    }
  }

  async function handleRetryFailed() {
    if (!jobId || !task?.taskId) return;
    setError("");
    setDownloadSuccess("");
    stopPolling();
    setRunning(true);
    try {
      const started = await postJson(
        `/api/jobs/${encodeURIComponent(jobId)}/ranking/retry/${encodeURIComponent(task.taskId)}`,
        {}
      );
      setTask(started);
      pollProgress(started.taskId);
    } catch (err) {
      setRunning(false);
      setError(err.message);
    }
  }

  async function pollProgress(taskId) {
    try {
      const snapshot = await fetchJson(`/api/ranking/progress/${encodeURIComponent(taskId)}`);
      setTask(snapshot);
      if (snapshot.status === "COMPLETED") {
        setRunning(false);
        const platforms = snapshot.ranking?.platforms || [];
        setActiveTab(platforms.length > 1 ? "COMBINED" : platforms[0] || "COMBINED");
        return;
      }
      if (snapshot.status === "FAILED") {
        setRunning(false);
        setError(snapshot.errorMessage || "Ranking task failed.");
        return;
      }
      pollTimerRef.current = setTimeout(() => pollProgress(taskId), 650);
    } catch (err) {
      setRunning(false);
      setError(err.message);
    }
  }

  async function handleDownload() {
    if (!jobId || !task?.taskId) {
      setError("Upload session expired or already deleted. Please upload your .xlsx file again.");
      return;
    }
    setError("");
    setDownloading(true);
    try {
      const url = `/api/jobs/${encodeURIComponent(jobId)}/ranking/download/${encodeURIComponent(task.taskId)}?filename=${encodeURIComponent(filename || "")}`;
      await downloadBlob(url, "cp_tracker_ranking.xlsx");
      setDownloadSuccess("Ranking workbook exported and your temporary upload folder was deleted from the server.");
      onTempDeleted();
    } catch (err) {
      setError(err.message);
    } finally {
      setDownloading(false);
    }
  }

  const ranking = task?.ranking;
  const isCompleted = task?.status === "COMPLETED" && Boolean(ranking);
  const platformProgressEntries = Object.entries(task?.platformProgress || {});
  const retryableCount = ranking?.totalRetryableCount ?? 0;

  const tabs = ranking
    ? [
        ...(ranking.platforms.length > 1 ? [{ key: "COMBINED", label: "Combined" }] : []),
        ...ranking.platforms.map((p) => ({ key: p, label: p })),
      ]
    : [];

  const isRating = ranking?.metric === "RATING";
  const isCombined = activeTab === "COMBINED";
  const rows = ranking
    ? isCombined
      ? ranking.combinedRows || []
      : ranking.platformRows?.[activeTab] || []
    : [];
  const errCount = rows.filter((r) => r.hasError).length;
  const statusLabel = ranking?.partial ? "Partial" : errCount > 0 ? "With Issues" : "Complete";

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
            <Award className="h-5 w-5 text-brand" />
            <h2 className="font-display text-lg font-semibold text-ink">Ranking (Per Platform &amp; Combined)</h2>
          </div>
          <p className="mt-1 text-sm text-ink-muted">
            Matches students by Register Number. Combined Rating scales each platform to 100 using the group&apos;s highest
            rating and averages across platforms (unrated counts as 0; failed cells show Incomplete, never 0).
          </p>
        </div>
      </div>

      {error ? (
        <div className="mt-4 flex items-start gap-2.5 rounded-xl border border-status-error/30 bg-status-error-bg px-4 py-3 text-sm text-status-error-ink">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
          <span>{error}</span>
        </div>
      ) : null}

      <div className="mt-4 space-y-4">
        <div>
          <span className="mb-2 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
            Platforms to Include
          </span>
          <div className="flex flex-wrap gap-2.5">
            {availablePlatforms.map((platform) => {
              const checked = selectedPlatforms.includes(platform);
              return (
                <label
                  key={platform}
                  className={`inline-flex cursor-pointer items-center gap-2 rounded-xl border px-3.5 py-2 text-sm font-semibold transition duration-150 ${
                    checked
                      ? "border-brand bg-brand-tint text-brand-on-tint"
                      : "border-outline-variant bg-surface-low text-ink-muted hover:text-ink"
                  }`}
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => togglePlatform(platform)}
                    className="accent-brand"
                  />
                  <span>{platform}</span>
                </label>
              );
            })}
          </div>
        </div>

        <div className="flex flex-wrap items-end gap-3">
          <div className="min-w-[260px] flex-1 max-w-md">
            <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">Rank By</label>
            <select value={metric} onChange={(e) => setMetric(e.target.value)} className="cp-input w-full">
              <option value="RATING">Rating (Scaled to 100 &amp; Averaged)</option>
              <option value="SOLVED_ALL_TIME">Problems Solved (All-time)</option>
              <option value="SOLVED_DATE_RANGE">Problems Solved (Date Range IST — Codeforces only)</option>
            </select>
          </div>
          <button type="button" disabled={running} onClick={startRanking} className="cp-btn-primary">
            <Play className="h-4 w-4" />
            {running ? "Running in Parallel..." : "Compute Ranking"}
          </button>
        </div>

        {metric === "SOLVED_DATE_RANGE" ? (
          <div className="flex flex-wrap items-end gap-3">
            <div>
              <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                From Date (IST)
              </label>
              <input
                type="date"
                value={startDate}
                onChange={(e) => setStartDate(e.target.value)}
                className="cp-input"
              />
            </div>
            <div>
              <label className="mb-1.5 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                To Date (IST)
              </label>
              <input
                type="date"
                value={endDate}
                onChange={(e) => setEndDate(e.target.value)}
                className="cp-input"
              />
            </div>
          </div>
        ) : null}
      </div>

      {platformProgressEntries.length > 0 && (running || isCompleted) ? (
        <div className="mt-5 space-y-2.5">
          <p className="text-xs font-semibold uppercase tracking-wide text-ink-muted">
            {running ? "Running selected platforms in parallel..." : "All selected platforms finished"}
          </p>
          <div className="grid gap-3 md:grid-cols-3">
            {platformProgressEntries.map(([platform, p]) => (
              <ProgressCard
                key={platform}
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
        </div>
      ) : null}

      {isCompleted ? (
        <motion.div
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          transition={{ duration: 0.2 }}
          className="mt-5 space-y-4"
        >
          {ranking.warningMessage ? (
            <div className="flex items-start gap-2.5 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              <span>
                <strong>{ranking.partial ? "Partial Ranking:" : "Ranking Notice:"}</strong> {ranking.warningMessage}
              </span>
            </div>
          ) : null}

          <div className="inline-flex flex-wrap gap-1.5 rounded-xl bg-surface-low p-1">
            {tabs.map((tab) => (
              <button
                key={tab.key}
                type="button"
                onClick={() => setActiveTab(tab.key)}
                className={`relative rounded-lg px-3.5 py-1.5 text-xs font-semibold transition duration-150 ${
                  activeTab === tab.key ? "text-white" : "text-ink-muted hover:text-ink"
                }`}
              >
                {activeTab === tab.key ? (
                  <motion.span
                    layoutId="ranking-tab-pill"
                    transition={{ duration: 0.16, ease: "easeOut" }}
                    className="absolute inset-0 rounded-lg bg-brand shadow-sm"
                  />
                ) : null}
                <span className="relative z-10">{tab.label}</span>
              </button>
            ))}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap gap-2">
              <span className="cp-pill">
                Status: <strong className="text-ink">{statusLabel}</strong>
              </span>
              <span className="cp-pill">
                Metric: <strong className="text-ink">{ranking.metricLabel}</strong>
              </span>
              <span className="cp-pill">
                Students: <strong className="font-mono text-ink tabular-nums">{rows.length}</strong>
              </span>
              {isRating
                ? (isCombined ? ranking.platforms : [activeTab]).map((p) => (
                    <span key={p} className="cp-pill">
                      {p} Max: <strong className="font-mono text-ink tabular-nums">{ranking.maxRatingByPlatform?.[p] ?? 0}</strong>
                    </span>
                  ))
                : null}
              <span className="cp-pill">
                Incomplete/Errors: <strong className="font-mono text-status-error tabular-nums">{errCount}</strong>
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
                    : "Re-run blocked or temporary failures and recalculate ranking"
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
                {downloading ? "Preparing .xlsx..." : downloadSuccess ? "Downloaded & Temp Deleted" : "Download Ranking .xlsx"}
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
                  <th className="px-3.5 py-2.5">Rank</th>
                  <th className="px-3.5 py-2.5">Register Number</th>
                  <th className="px-3.5 py-2.5">Student Name</th>
                  {isCombined ? (
                    ranking.platforms.map((p) => (
                      <FragmentHeaders key={p} platform={p} isRating={isRating} />
                    ))
                  ) : (
                    <>
                      <th className="px-3.5 py-2.5">{activeTab} Handle</th>
                      <th className="px-3.5 py-2.5">{isRating ? "Rating" : "Problems Solved"}</th>
                      {isRating ? <th className="px-3.5 py-2.5">Scaled (/100)</th> : null}
                    </>
                  )}
                  {isCombined ? (
                    <th className="px-3.5 py-2.5">{isRating ? "Combined Score" : "Total Solved"}</th>
                  ) : null}
                  <th className="px-3.5 py-2.5">Notes</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/40">
                {rows.map((row) => (
                  <tr
                    key={row.registerNumber}
                    className={row.hasError ? "bg-status-error-bg/35" : "hover:bg-surface-low/50"}
                  >
                    <td className="px-3.5 py-2.5">
                      <RankBadge rankDisplay={row.rankDisplay} hasError={row.hasError} />
                    </td>
                    <td className="px-3.5 py-2.5">
                      <code className="rounded bg-surface-mid px-2 py-0.5 font-mono text-xs font-medium text-ink tabular-nums">
                        {row.registerNumber}
                      </code>
                    </td>
                    <td className="px-3.5 py-2.5 font-medium text-ink">{row.studentName}</td>
                    {isCombined ? (
                      ranking.platforms.map((p) => {
                        const rawVal = row.rawDisplayByPlatform?.[p] || "";
                        const cellStatus = row.cellStatusByPlatform?.[p];
                        const hasScaled =
                          row.scaledByPlatform && Object.prototype.hasOwnProperty.call(row.scaledByPlatform, p);
                        return (
                          <CombinedPlatformCells
                            key={p}
                            rawVal={rawVal}
                            cellStatus={cellStatus}
                            isRating={isRating}
                            hasScaled={hasScaled}
                            scaledVal={hasScaled ? row.scaledByPlatform[p] : null}
                          />
                        );
                      })
                    ) : (
                      <>
                        <td className="px-3.5 py-2.5 font-mono text-xs text-ink">
                          {row.handles?.[activeTab] ? row.handles[activeTab] : <StatusChip value="Blank" statusType="INVALID_USER" />}
                        </td>
                        <td className="px-3.5 py-2.5">
                          <StatusChip
                            value={row.rawDisplayByPlatform?.[activeTab] || ""}
                            statusType={row.cellStatusByPlatform?.[activeTab]}
                          />
                        </td>
                        {isRating ? (
                          <td className="px-3.5 py-2.5 font-mono text-xs tabular-nums">
                            {row.scaledByPlatform &&
                            Object.prototype.hasOwnProperty.call(row.scaledByPlatform, activeTab) ? (
                              Number(row.scaledByPlatform[activeTab]).toFixed(2)
                            ) : (
                              <StatusChip
                                value={row.rawDisplayByPlatform?.[activeTab] || "Incomplete"}
                                statusType={row.cellStatusByPlatform?.[activeTab]}
                              />
                            )}
                          </td>
                        ) : null}
                      </>
                    )}
                    {isCombined ? (
                      <td className="px-3.5 py-2.5">
                        <StatusChip value={row.scoreDisplay} statusType={row.hasError ? "INCOMPLETE" : "SUCCESS"} />
                      </td>
                    ) : null}
                    <td className="px-3.5 py-2.5 text-xs text-ink-muted">{row.notes || ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </motion.div>
      ) : null}
    </motion.section>
  );
}

function FragmentHeaders({ platform, isRating }) {
  return (
    <>
      <th className="px-3.5 py-2.5">{platform} {isRating ? "Rating" : "Solved"}</th>
      {isRating ? <th className="px-3.5 py-2.5">{platform} / 100</th> : null}
    </>
  );
}

function CombinedPlatformCells({ rawVal, cellStatus, isRating, hasScaled, scaledVal }) {
  return (
    <>
      <td className="px-3.5 py-2.5">
        <StatusChip value={rawVal} statusType={cellStatus} />
      </td>
      {isRating ? (
        <td className="px-3.5 py-2.5 font-mono text-xs tabular-nums">
          {hasScaled ? Number(scaledVal).toFixed(2) : <StatusChip value={rawVal || "Incomplete"} statusType={cellStatus} />}
        </td>
      ) : null}
    </>
  );
}
