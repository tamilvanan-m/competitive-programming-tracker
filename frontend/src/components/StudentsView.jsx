import { useMemo, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowRight,
  ChevronDown,
  ChevronUp,
  Download,
  FileSpreadsheet,
  Search,
  Trash2,
  UploadCloud,
  X,
} from "lucide-react";
import { MAX_FILE_SIZE_BYTES, formatFileSize } from "../constants";
import { PlatformDot, StatusChip } from "./StatusChip";

export function StudentsView({
  selectedPlatforms,
  selectedFile,
  onSelectFile,
  onClearFile,
  uploading,
  uploadError,
  onUpload,
  preview,
  activeJobId,
  onClearSession,
  onNavigate,
}) {
  const [dragging, setDragging] = useState(false);
  const [search, setSearch] = useState("");
  const [warningsOpen, setWarningsOpen] = useState(true);

  const hasCF = selectedPlatforms.includes("Codeforces");
  const tempDeleted = Boolean(preview && !activeJobId);

  const filteredStudents = useMemo(() => {
    const list = preview?.students || [];
    const q = search.trim().toLowerCase();
    if (!q) return list;
    return list.filter((s) => {
      if (s.registerNumber?.toLowerCase().includes(q)) return true;
      if (s.displayName?.toLowerCase().includes(q)) return true;
      return Object.values(s.usernames || {}).some((u) => u && String(u).toLowerCase().includes(q));
    });
  }, [preview, search]);

  const warningCount = preview?.warnings?.length || 0;
  const studentCount = preview?.students?.length || 0;
  const issuesStudentsCount = useMemo(
    () => (preview?.students || []).filter((s) => s.issues && s.issues.length > 0).length,
    [preview]
  );

  function handleFileInput(file) {
    if (!file) return;
    onSelectFile(file);
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="space-y-5"
    >
      {/* Upload Card */}
      <section className="cp-card">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="font-display text-lg font-semibold text-ink">Upload Student Roster</h2>
            <p className="mt-1 text-xs text-ink-muted sm:text-sm">
              Separate sheets (<code className="rounded bg-elevated px-1.5 py-0.5 font-mono text-[11px] text-ink">Codeforces</code>,{" "}
              <code className="rounded bg-elevated px-1.5 py-0.5 font-mono text-[11px] text-ink">LeetCode</code>,{" "}
              <code className="rounded bg-elevated px-1.5 py-0.5 font-mono text-[11px] text-ink">CodeChef</code>) or one sheet with{" "}
              <code className="rounded bg-elevated px-1.5 py-0.5 font-mono text-[11px] text-ink">&lt;Platform&gt; ID</code> columns.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="cp-pill font-mono text-[11px]">.xlsx &middot; max 2 MB &middot; 200 rows/sheet</span>
            <a href="/api/sample-template" className="cp-btn-secondary sm:hidden px-3 py-1.5 text-xs">
              <Download className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Template .xlsx</span>
            </a>
          </div>
        </div>

        <form onSubmit={onUpload} className="mt-4 space-y-4">
          <label
            htmlFor="excel-upload"
            onDragOver={(e) => {
              e.preventDefault();
              setDragging(true);
            }}
            onDragLeave={() => setDragging(false)}
            onDrop={(e) => {
              e.preventDefault();
              setDragging(false);
              const dropped = e.dataTransfer?.files?.[0];
              if (dropped) handleFileInput(dropped);
            }}
            className={`flex cursor-pointer flex-col items-center justify-center gap-2.5 rounded-xl border-2 border-dashed px-5 py-7 text-center transition duration-150 focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-lime-accent ${
              dragging
                ? "border-lime-accent bg-lime-accent/[0.08]"
                : "border-line-strong bg-well/60 hover:border-lime-accent/60 hover:bg-well"
            }`}
          >
            <div className="flex h-11 w-11 items-center justify-center rounded-xl border border-line-strong bg-surface text-lime-text">
              {selectedFile ? (
                <FileSpreadsheet className="h-5 w-5" aria-hidden="true" />
              ) : (
                <UploadCloud className="h-5 w-5" aria-hidden="true" />
              )}
            </div>

            {selectedFile ? (
              <div className="space-y-1">
                <p className="font-mono text-sm font-semibold text-ink break-all">{selectedFile.name}</p>
                <p className="text-xs text-ink-muted tabular-nums">
                  {formatFileSize(selectedFile.size)} &middot; Limit {formatFileSize(MAX_FILE_SIZE_BYTES)} &middot; Click or drop to replace
                </p>
              </div>
            ) : (
              <div className="space-y-1">
                <p className="text-sm font-semibold text-ink">Drop your .xlsx workbook here, or click to browse</p>
                <p className="text-xs text-ink-muted">Strict OOXML .xlsx only &middot; 5 uploads/min &middot; Auto-deleted after 2 hours of inactivity or on demand</p>
              </div>
            )}

            <input
              id="excel-upload"
              type="file"
              accept=".xlsx"
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) handleFileInput(file);
                e.target.value = "";
              }}
              className="sr-only"
            />
          </label>

          {uploadError ? (
            <div
              role="alert"
              className="flex items-start gap-2.5 rounded-lg border border-status-error/30 bg-status-error-bg px-3.5 py-2.5 text-sm text-status-error-ink"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{uploadError}</span>
            </div>
          ) : null}

          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2.5">
              <button
                type="submit"
                disabled={uploading || !selectedFile || selectedPlatforms.length === 0}
                className="cp-btn-lime"
              >
                <UploadCloud className="h-4 w-4" aria-hidden="true" />
                <span>{uploading ? "Uploading & Parsing..." : "Upload & Preview Students"}</span>
              </button>

              {selectedFile && !uploading ? (
                <button type="button" onClick={onClearFile} className="cp-btn-ghost text-xs">
                  <X className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Remove file</span>
                </button>
              ) : null}
            </div>

            {preview ? (
              <button type="button" onClick={onClearSession} className="cp-btn-secondary px-3 py-1.5 text-xs">
                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Clear &amp; Delete Temp File</span>
              </button>
            ) : null}
          </div>
        </form>
      </section>

      {/* Post-download Temp Deleted Notice */}
      {tempDeleted ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-xl border border-status-warning/30 bg-status-warning-bg px-4 py-3 text-sm text-status-warning-ink"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>
            <strong>Temporary workbook deleted from server after export.</strong> You can still inspect the preview and
            results below, or re-upload your downloaded <code className="font-mono text-xs">.xlsx</code> to append another
            column or run new checks.
          </span>
        </div>
      ) : null}

      {/* Student Preview Table */}
      {preview ? (
        <section className="cp-card space-y-4">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h3 className="font-display text-base font-semibold text-ink">Parsed Students</h3>
              <p className="mt-0.5 text-xs text-ink-muted">
                Source: <span className="font-mono text-ink">{preview.filename}</span> &middot; Active upload parsed:{" "}
                <span className="text-ink font-medium">{preview.selectedPlatforms.join(", ")}</span>
              </p>
            </div>

            {/* Quick Workflow Jumps */}
            <div className="flex flex-wrap items-center gap-2">
              <button type="button" onClick={() => onNavigate("contest")} className="cp-btn-secondary px-3 py-1.5 text-xs">
                <span>Contest</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
              {hasCF ? (
                <>
                  <button type="button" onClick={() => onNavigate("date")} className="cp-btn-secondary px-3 py-1.5 text-xs">
                    <span>Particular Date</span>
                  </button>
                  <button type="button" onClick={() => onNavigate("range")} className="cp-btn-secondary px-3 py-1.5 text-xs">
                    <span>Date Range</span>
                  </button>
                </>
              ) : null}
              <button type="button" onClick={() => onNavigate("ranking")} className="cp-btn-secondary px-3 py-1.5 text-xs">
                <span>Ranking</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
            </div>
          </div>

          {/* Summary KPI Strip */}
          <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4 lg:grid-cols-5">
            <div className="cp-well px-3.5 py-2.5">
              <div className="font-mono text-xl font-bold text-lime-text tabular-nums">{studentCount}</div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">Unique Students</div>
            </div>
            {Object.entries(preview.sheetCounts || {}).map(([platform, count]) => (
              <div key={platform} className="cp-well px-3.5 py-2.5">
                <div className="flex items-center gap-1.5 font-mono text-xl font-bold text-ink tabular-nums">
                  <PlatformDot platform={platform} />
                  <span>{count}</span>
                </div>
                <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">{platform} Rows</div>
              </div>
            ))}
            <div className="cp-well px-3.5 py-2.5">
              <div
                className={`font-mono text-xl font-bold tabular-nums ${
                  warningCount > 0 || issuesStudentsCount > 0 ? "text-status-warning" : "text-ink"
                }`}
              >
                {warningCount > 0 ? warningCount : issuesStudentsCount}
              </div>
              <div className="text-[11px] font-medium uppercase tracking-wide text-ink-subtle">
                {warningCount > 0 ? "Warnings" : "Flagged Rows"}
              </div>
            </div>
          </div>

          {/* Collapsible Warnings */}
          {warningCount > 0 ? (
            <div className="rounded-lg border border-status-warning/30 bg-status-warning-bg text-status-warning-ink">
              <button
                type="button"
                aria-expanded={warningsOpen}
                onClick={() => setWarningsOpen((v) => !v)}
                className="flex w-full items-center justify-between gap-2 px-3.5 py-2.5 text-left text-xs font-semibold"
              >
                <span className="flex items-center gap-2">
                  <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
                  <span>Warnings Found ({warningCount})</span>
                </span>
                {warningsOpen ? (
                  <ChevronUp className="h-4 w-4 shrink-0" aria-hidden="true" />
                ) : (
                  <ChevronDown className="h-4 w-4 shrink-0" aria-hidden="true" />
                )}
              </button>
              {warningsOpen ? (
                <ul className="border-t border-status-warning/20 px-8 py-2.5 list-disc space-y-1 text-xs">
                  {preview.warnings.map((w, idx) => (
                    <li key={idx}>{w}</li>
                  ))}
                </ul>
              ) : null}
            </div>
          ) : null}

          {/* Search Bar */}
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
              Showing {filteredStudents.length} of {studentCount}
            </span>
          </div>

          {/* Table */}
          <div className="overflow-x-auto rounded-lg border border-line">
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-line bg-well text-[11px] font-semibold uppercase tracking-wider text-ink-subtle">
                  <th className="px-3.5 py-2.5 w-12">#</th>
                  <th className="px-3.5 py-2.5">Register Number</th>
                  <th className="px-3.5 py-2.5">Student Name</th>
                  {preview.selectedPlatforms.map((platform) => (
                    <th key={platform} className="px-3.5 py-2.5">
                      <span className="inline-flex items-center gap-1.5">
                        <PlatformDot platform={platform} />
                        <span>{platform}</span>
                      </span>
                    </th>
                  ))}
                  <th className="px-3.5 py-2.5">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line/70">
                {filteredStudents.length === 0 ? (
                  <tr>
                    <td
                      colSpan={4 + preview.selectedPlatforms.length}
                      className="px-4 py-8 text-center text-sm text-ink-muted"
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
                        className={hasIssues ? "bg-status-warning-bg/35" : "hover:bg-elevated/40 transition-colors"}
                      >
                        <td className="px-3.5 py-2.5 font-mono text-xs text-ink-subtle tabular-nums">{idx + 1}</td>
                        <td className="px-3.5 py-2.5">
                          <code className="rounded bg-well border border-line px-2 py-0.5 font-mono text-xs font-medium text-ink tabular-nums">
                            {student.registerNumber}
                          </code>
                        </td>
                        <td className="px-3.5 py-2.5 font-medium text-ink whitespace-nowrap">{student.displayName}</td>
                        {preview.selectedPlatforms.map((platform) => {
                          const hasKey = Object.prototype.hasOwnProperty.call(student.usernames || {}, platform);
                          const uname = hasKey ? student.usernames[platform] : null;
                          if (!hasKey) {
                            return (
                              <td key={platform} className="px-3.5 py-2.5">
                                <StatusChip value="Not in sheet" />
                              </td>
                            );
                          }
                          if (!uname) {
                            return (
                              <td key={platform} className="px-3.5 py-2.5">
                                <StatusChip value="Blank" statusType="INVALID_USER" />
                              </td>
                            );
                          }
                          return (
                            <td key={platform} className="px-3.5 py-2.5 font-mono text-xs text-ink">
                              {uname}
                            </td>
                          );
                        })}
                        <td className="px-3.5 py-2.5">
                          {hasIssues ? (
                            <span className="inline-flex items-center rounded-md border border-status-warning/25 bg-status-warning-bg px-2 py-0.5 text-xs font-medium text-status-warning-ink">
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
      ) : null}
    </motion.div>
  );
}
