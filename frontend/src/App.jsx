import { useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import { AlertCircle, CheckCircle2, Code2, Download, FileSpreadsheet, ShieldCheck, UploadCloud } from "lucide-react";
import { deleteJob, uploadWorkbook } from "./api";
import { PlatformFetchCard } from "./components/PlatformFetchCard";
import { RankingCard } from "./components/RankingCard";
import { StudentsPreviewCard } from "./components/StudentsPreviewCard";

const ALL_PLATFORMS = ["Codeforces", "LeetCode", "CodeChef"];

export default function App() {
  const [selectedPlatforms, setSelectedPlatforms] = useState(ALL_PLATFORMS);
  const [selectedFile, setSelectedFile] = useState(null);
  const [dragging, setDragging] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [uploadError, setUploadError] = useState("");
  const [preview, setPreview] = useState(null);
  const [activeJobId, setActiveJobId] = useState(null);

  function togglePlatform(platform) {
    setSelectedPlatforms((prev) =>
      prev.includes(platform) ? prev.filter((p) => p !== platform) : [...prev, platform]
    );
  }

  function handleFileChosen(file) {
    setUploadError("");
    if (file) {
      setSelectedFile(file);
    }
  }

  async function handleUpload(e) {
    e.preventDefault();
    setUploadError("");

    if (selectedPlatforms.length === 0) {
      setUploadError("Please select at least one platform.");
      return;
    }
    if (!selectedFile) {
      setUploadError("Please choose an .xlsx file to upload.");
      return;
    }

    setUploading(true);
    try {
      await deleteJob(activeJobId);
      const data = await uploadWorkbook(selectedFile, selectedPlatforms);
      setPreview(data);
      setActiveJobId(data.jobId);
    } catch (err) {
      setPreview(null);
      setActiveJobId(null);
      setUploadError(err.message);
    } finally {
      setUploading(false);
    }
  }

  async function handleClearAll() {
    await deleteJob(activeJobId);
    setPreview(null);
    setActiveJobId(null);
    setSelectedFile(null);
    setUploadError("");
  }

  return (
    <div className="min-h-screen bg-canvas text-ink">
      <header className="border-b border-outline-variant/60 bg-white/90 backdrop-blur">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-4 px-4 py-4 sm:px-6">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand text-white shadow-sm">
              <Code2 className="h-5 w-5" />
            </div>
            <div>
              <h1 className="font-display text-xl font-bold tracking-tight text-ink sm:text-2xl">CP Tracker</h1>
              <p className="text-xs text-ink-muted sm:text-sm">
                Faculty dashboard for Codeforces, LeetCode &amp; CodeChef attendance, solved counts, and rankings
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-surface-low px-3 py-1.5 text-xs font-medium text-ink-muted">
              <ShieldCheck className="h-3.5 w-3.5 text-status-success" />
              No Login &middot; No DB &middot; Auto-Delete
            </span>
            <a href="/api/sample-template" className="cp-btn-secondary px-3.5 py-2 text-xs">
              <Download className="h-3.5 w-3.5" />
              Download Sample .xlsx
            </a>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-7xl space-y-6 px-4 py-6 sm:px-6 sm:py-8">
        <motion.section
          initial={{ opacity: 0, y: 8 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.22, ease: [0.2, 0, 0, 1] }}
          className="cp-card"
        >
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h2 className="font-display text-lg font-semibold text-ink">
                Step 1: Upload Student Excel &amp; Select Platforms
              </h2>
              <p className="mt-1 text-sm text-ink-muted">
                Use separate sheets (<code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">Codeforces</code>,{" "}
                <code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">LeetCode</code>,{" "}
                <code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">CodeChef</code>) <strong>or</strong>{" "}
                one general sheet with <code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">Codeforces ID</code>,{" "}
                <code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">LeetCode ID</code>,{" "}
                <code className="rounded bg-surface-mid px-1.5 py-0.5 font-mono text-xs">CodeChef ID</code> (missing sheets auto-create on first download).
              </p>
            </div>
            <span className="cp-pill">.xlsx only &middot; max 2 MB &middot; 200 rows/sheet &middot; 5 uploads/min</span>
          </div>

          <form onSubmit={handleUpload} className="mt-5 space-y-5">
            <div>
              <span className="mb-2 block text-xs font-semibold uppercase tracking-wide text-ink-muted">
                Platforms to Fetch
              </span>
              <div className="flex flex-wrap gap-2.5">
                {ALL_PLATFORMS.map((platform) => {
                  const checked = selectedPlatforms.includes(platform);
                  return (
                    <label
                      key={platform}
                      className={`inline-flex cursor-pointer items-center gap-2 rounded-xl border px-4 py-2.5 text-sm font-semibold transition duration-150 ${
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

            <label
              onDragOver={(e) => {
                e.preventDefault();
                setDragging(true);
              }}
              onDragLeave={() => setDragging(false)}
              onDrop={(e) => {
                e.preventDefault();
                setDragging(false);
                const dropped = e.dataTransfer?.files?.[0];
                if (dropped) handleFileChosen(dropped);
              }}
              className={`flex cursor-pointer flex-col items-center justify-center gap-2 rounded-2xl border-2 border-dashed p-6 text-center transition duration-150 ${
                dragging
                  ? "border-brand bg-brand-tint/60"
                  : "border-outline-variant/80 bg-surface-low/60 hover:border-brand/60 hover:bg-brand-tint/30"
              }`}
            >
              <div className="flex h-11 w-11 items-center justify-center rounded-full bg-brand-tint text-brand">
                {selectedFile ? <FileSpreadsheet className="h-5 w-5" /> : <UploadCloud className="h-5 w-5" />}
              </div>
              {selectedFile ? (
                <div className="space-y-0.5">
                  <p className="font-mono text-sm font-semibold text-ink">{selectedFile.name}</p>
                  <p className="text-xs text-ink-muted">Click or drop another .xlsx file to replace</p>
                </div>
              ) : (
                <div className="space-y-0.5">
                  <p className="text-sm font-semibold text-ink">Drop your .xlsx workbook here, or click to browse</p>
                  <p className="text-xs text-ink-muted">Strict OOXML .xlsx only &middot; up to 2 MB</p>
                </div>
              )}
              <input
                type="file"
                accept=".xlsx"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) handleFileChosen(file);
                }}
                className="sr-only"
              />
            </label>

            {uploadError ? (
              <div className="flex items-start gap-2.5 rounded-xl border border-status-error/30 bg-status-error-bg px-4 py-3 text-sm text-status-error-ink">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
                <span>{uploadError}</span>
              </div>
            ) : null}

            <div className="flex flex-wrap items-center gap-3">
              <button type="submit" disabled={uploading} className="cp-btn-primary">
                <CheckCircle2 className="h-4 w-4" />
                {uploading ? "Uploading & Parsing..." : "Upload & Preview Students"}
              </button>
            </div>
          </form>
        </motion.section>

        <AnimatePresence mode="wait">
          {preview ? (
            <div key={preview.jobId} className="space-y-6">
              <StudentsPreviewCard preview={preview} onClear={handleClearAll} />

              {preview.selectedPlatforms.map((platform) => (
                <PlatformFetchCard
                  key={`${preview.jobId}-${platform}`}
                  platform={platform}
                  jobId={activeJobId}
                  filename={preview.filename}
                  onTempDeleted={() => setActiveJobId(null)}
                />
              ))}

              <RankingCard
                jobId={activeJobId}
                filename={preview.filename}
                availablePlatforms={preview.selectedPlatforms}
                onTempDeleted={() => setActiveJobId(null)}
              />
            </div>
          ) : null}
        </AnimatePresence>
      </main>
    </div>
  );
}
