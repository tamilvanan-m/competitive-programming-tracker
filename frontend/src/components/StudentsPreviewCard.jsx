import { motion } from "framer-motion";
import { AlertTriangle, Trash2, Users } from "lucide-react";
import { StatusChip } from "./StatusChip";

export function StudentsPreviewCard({ preview, onClear }) {
  return (
    <motion.section
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
      className="cp-card"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <Users className="h-5 w-5 text-brand" />
            <h2 className="font-display text-lg font-semibold text-ink">Uploaded Students Preview</h2>
          </div>
          <p className="mt-1 text-sm text-ink-muted">
            File: <strong className="text-ink">{preview.filename}</strong> &middot; Unique Students (by Register
            Number): <strong className="font-mono text-ink tabular-nums">{preview.students.length}</strong>
          </p>
        </div>

        <button type="button" onClick={onClear} className="cp-btn-secondary px-3 py-2 text-xs">
          <Trash2 className="h-3.5 w-3.5" />
          Clear &amp; Delete Temp File
        </button>
      </div>

      <div className="mt-4 flex flex-wrap gap-2">
        {Object.entries(preview.sheetCounts || {}).map(([platform, count]) => (
          <span key={platform} className="cp-pill">
            {platform}: <strong className="font-mono text-ink tabular-nums">{count}</strong> rows
          </span>
        ))}
      </div>

      {preview.warnings && preview.warnings.length > 0 ? (
        <div className="mt-4 rounded-xl border border-status-warning/30 bg-status-warning-bg p-3.5 text-sm text-status-warning-ink">
          <div className="flex items-center gap-2 font-semibold">
            <AlertTriangle className="h-4 w-4 shrink-0" />
            <span>Warnings Found ({preview.warnings.length})</span>
          </div>
          <ul className="mt-1.5 list-disc space-y-1 pl-5 text-xs">
            {preview.warnings.map((w, idx) => (
              <li key={idx}>{w}</li>
            ))}
          </ul>
        </div>
      ) : null}

      <div className="mt-4 overflow-x-auto rounded-xl border border-outline-variant/60">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-outline-variant/60 bg-surface-low text-xs font-semibold uppercase tracking-wide text-ink-muted">
              <th className="px-3.5 py-2.5">#</th>
              <th className="px-3.5 py-2.5">Register Number</th>
              <th className="px-3.5 py-2.5">Student Name</th>
              {preview.selectedPlatforms.map((platform) => (
                <th key={platform} className="px-3.5 py-2.5">
                  {platform} Username
                </th>
              ))}
              <th className="px-3.5 py-2.5">Notes</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-outline-variant/40">
            {preview.students.map((student, index) => {
              const hasIssues = student.issues && student.issues.length > 0;
              return (
                <tr key={student.registerNumber} className={hasIssues ? "bg-status-warning-bg/35" : "hover:bg-surface-low/50"}>
                  <td className="px-3.5 py-2.5 font-mono text-xs text-ink-muted tabular-nums">{index + 1}</td>
                  <td className="px-3.5 py-2.5">
                    <code className="rounded bg-surface-mid px-2 py-0.5 font-mono text-xs font-medium text-ink tabular-nums">
                      {student.registerNumber}
                    </code>
                  </td>
                  <td className="px-3.5 py-2.5 font-medium text-ink">{student.displayName}</td>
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
                          <span className="inline-flex items-center rounded-full bg-status-warning-bg px-2.5 py-0.5 text-xs font-semibold text-status-warning-ink">
                            Blank (Error on fetch)
                          </span>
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
                      <span className="inline-flex items-center rounded-full bg-status-warning-bg px-2.5 py-0.5 text-xs font-semibold text-status-warning-ink">
                        {student.issues.join("; ")}
                      </span>
                    ) : (
                      <StatusChip value="Ready" />
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </motion.section>
  );
}
