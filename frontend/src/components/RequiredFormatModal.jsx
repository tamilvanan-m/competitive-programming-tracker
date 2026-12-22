import { useEffect, useRef } from "react";
import { createPortal } from "react-dom";
import { Download, FileSpreadsheet, X } from "lucide-react";

const SAMPLE_FILES = [
  {
    href: "/samples/sample_separate_sheets.xlsx",
    filename: "sample_separate_sheets.xlsx",
    title: "Separate Sheets per Platform",
    desc: "Codeforces, LeetCode, and CodeChef tabs (Register Number, Name, Username)",
  },
  {
    href: "/samples/sample_master_sheet.xlsx",
    filename: "sample_master_sheet.xlsx",
    title: "One Master Sheet",
    desc: "Single Students tab with LEETCODE ID, CODECHEF ID, and CODEFORCES ID",
  },
  {
    href: "/samples/sample_reference_style.xlsx",
    filename: "sample_reference_style.xlsx",
    title: "Reference Tracker Format",
    desc: "INDEX + platform sheets with contest headers, links, and summary rows",
  },
];

const FOCUSABLE_SELECTOR = [
  "a[href]",
  "button:not([disabled])",
  "input:not([disabled])",
  "select:not([disabled])",
  "textarea:not([disabled])",
  '[tabindex]:not([tabindex="-1"])',
].join(",");

export function RequiredFormatModal({ open, onClose, triggerRef }) {
  const dialogRef = useRef(null);
  const closeBtnRef = useRef(null);
  const wasOpenRef = useRef(false);

  // Lock page scroll without layout shift while open
  useEffect(() => {
    if (!open) return undefined;

    const prevOverflow = document.body.style.overflow;
    const prevPaddingRight = document.body.style.paddingRight;
    const scrollbarWidth = window.innerWidth - document.documentElement.clientWidth;

    document.body.style.overflow = "hidden";
    if (scrollbarWidth > 0) {
      document.body.style.paddingRight = `${scrollbarWidth}px`;
    }

    return () => {
      document.body.style.overflow = prevOverflow;
      document.body.style.paddingRight = prevPaddingRight;
    };
  }, [open]);

  // Focus management: move focus in on open, return focus to chip on close
  useEffect(() => {
    if (open) {
      wasOpenRef.current = true;
      closeBtnRef.current?.focus();
    } else if (wasOpenRef.current) {
      wasOpenRef.current = false;
      triggerRef?.current?.focus();
    }
  }, [open, triggerRef]);

  // Escape key & Tab focus trap
  useEffect(() => {
    if (!open) return undefined;

    function handleKeyDown(e) {
      if (e.key === "Escape") {
        e.preventDefault();
        onClose();
        return;
      }

      if (e.key === "Tab" && dialogRef.current) {
        const focusables = Array.from(dialogRef.current.querySelectorAll(FOCUSABLE_SELECTOR)).filter(
          (el) => el.offsetParent !== null
        );
        if (focusables.length === 0) {
          e.preventDefault();
          return;
        }
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        const active = document.activeElement;

        if (e.shiftKey) {
          if (active === first || !dialogRef.current.contains(active)) {
            e.preventDefault();
            last.focus();
          }
        } else if (active === last || !dialogRef.current.contains(active)) {
          e.preventDefault();
          first.focus();
        }
      }
    }

    document.addEventListener("keydown", handleKeyDown);
    return () => document.removeEventListener("keydown", handleKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  return createPortal(
    <div
      className="cp-modal-overlay"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        ref={dialogRef}
        id="required-format-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="required-format-dialog-title"
        className="cp-modal-panel flex flex-col overflow-hidden rounded-2xl border border-outline-variant bg-card text-ink shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <header className="shrink-0 flex items-center justify-between gap-3 border-b border-outline-variant px-5 py-4">
          <h2
            id="required-format-dialog-title"
            className="font-title text-base sm:text-lg font-semibold text-ink"
          >
            Required column format
          </h2>
          <button
            ref={closeBtnRef}
            type="button"
            onClick={onClose}
            aria-label="Close required column format"
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-ink-muted transition-colors hover:bg-surface-container hover:text-ink focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>

        {/* Scrollable Body */}
        <div className="cp-scroll flex-1 min-h-0 overflow-y-auto px-5 py-4 space-y-4 text-xs sm:text-sm text-ink-muted leading-relaxed">
          <section className="space-y-1.5">
            <h3 className="font-title text-sm font-semibold text-ink">1. File Format &amp; Limits</h3>
            <ul className="list-disc pl-5 space-y-1">
              <li>
                <strong className="text-ink">Format:</strong> Standard{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">.xlsx</code>{" "}
                only (macro-enabled{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">.xlsm</code>,{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">.xls</code>,
                and{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">.csv</code>{" "}
                are rejected).
              </li>
              <li>
                <strong className="text-ink">Max file size:</strong> 2 MB (must be non-empty).
              </li>
              <li>
                <strong className="text-ink">Max students:</strong> 200 students per sheet and 600 total rows across
                selected sheets.
              </li>
              <li>
                <strong className="text-ink">Upload rate limit:</strong> 5 uploads per minute per IP.
              </li>
              <li>
                <strong className="text-ink">Privacy:</strong> Temporary upload files are kept for up to 2 hours after
                your last activity so downloads can be repeated, then auto-deleted — or click &quot;Delete my data now&quot;
                anytime.
              </li>
            </ul>
          </section>

          <section className="space-y-1.5">
            <h3 className="font-title text-sm font-semibold text-ink">2. Sheet Layout (Choose Either Option)</h3>
            <ul className="list-disc pl-5 space-y-1.5">
              <li>
                <strong className="text-ink">Option A &mdash; Separate sheets per platform</strong> (recommended; extra
                sheets like{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">INDEX</code>{" "}
                or{" "}
                <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">check</code>{" "}
                are ignored):
                <div className="mt-1">
                  Sheet names (case-insensitive):{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Codeforces
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    LeetCode
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    CodeChef
                  </code>
                </div>
              </li>
              <li>
                <strong className="text-ink">Option B &mdash; One combined sheet for multiple platforms:</strong>
                <div className="mt-1">
                  Use platform-specific handle columns such as{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Codeforces ID
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    LeetCode ID
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    CodeChef ID
                  </code>{" "}
                  (also accepts{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Username
                  </code>{" "}
                  or{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Handle
                  </code>{" "}
                  after the platform name).
                </div>
              </li>
            </ul>
          </section>

          <section className="space-y-1.5">
            <h3 className="font-title text-sm font-semibold text-ink">
              3. Required Columns (case-insensitive; scanned in the top 10 rows)
            </h3>
            <p>Headers can sit on Row 1, Row 2 (e.g. if Row 1 has contest titles), or anywhere in the first 10 rows:</p>
            <ul className="list-disc pl-5 space-y-1.5">
              <li>
                <strong className="text-ink">Register Number</strong> (must be unique per sheet; used to match students
                across sheets)
                <div className="mt-0.5">
                  Accepted headers:{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Register Number
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    REG NUMBER
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Reg No
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Register No
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Registration Number
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Reg. No
                  </code>
                  ,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Reg. Number
                  </code>
                </div>
              </li>
              <li>
                <strong className="text-ink">Name</strong>
                <div className="mt-0.5">
                  Accepted headers:{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">Name</code>,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                    Student Name
                  </code>
                </div>
              </li>
              <li>
                <strong className="text-ink">Username / Handle</strong>
                <div className="mt-0.5 space-y-1">
                  <p>
                    On a dedicated platform sheet:{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      Username
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      User Name
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      Handle
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      User ID
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; ID
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; Username
                    </code>
                    , or{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; Handle
                    </code>
                  </p>
                  <p>
                    On a single combined sheet:{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; ID
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; Username
                    </code>
                    , or{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      &lt;Platform&gt; Handle
                    </code>{" "}
                    (e.g.{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      Codeforces ID
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      LeetCode Username
                    </code>
                    ,{" "}
                    <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">
                      CodeChef Handle
                    </code>
                    )
                  </p>
                </div>
              </li>
            </ul>
          </section>

          <section className="space-y-2 border-t border-outline-variant pt-3">
            <h3 className="font-title text-sm font-semibold text-ink">Sample Excel Files (.xlsx)</h3>
            <div className="space-y-2">
              {SAMPLE_FILES.map((sample) => (
                <a
                  key={sample.filename}
                  href={sample.href}
                  download={sample.filename}
                  className="flex items-center justify-between gap-3 rounded-xl border border-outline-variant bg-surface-low px-3 py-2.5 transition-colors hover:border-primary hover:bg-primary-tint/70 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
                >
                  <span className="flex items-start gap-2.5 min-w-0">
                    <FileSpreadsheet className="mt-0.5 h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                    <span className="min-w-0">
                      <span className="block text-xs font-semibold text-ink">{sample.title}</span>
                      <span className="block text-[11px] text-ink-muted">{sample.desc}</span>
                    </span>
                  </span>
                  <span className="inline-flex shrink-0 items-center gap-1 rounded-lg border border-outline-variant bg-card px-2.5 py-1 text-[11px] font-semibold text-primary">
                    <Download className="h-3 w-3" aria-hidden="true" />
                    <span>.xlsx</span>
                  </span>
                </a>
              ))}
            </div>
          </section>
        </div>

        {/* Footer */}
        <footer className="shrink-0 flex items-center justify-end border-t border-outline-variant px-5 py-3">
          <button
            type="button"
            onClick={onClose}
            className="cp-btn-primary min-h-[38px] px-5 py-2 text-xs sm:text-sm"
          >
            Got it
          </button>
        </footer>
      </div>
    </div>,
    document.body
  );
}
