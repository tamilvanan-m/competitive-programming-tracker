import { useEffect, useRef, useState } from "react";
import { motion } from "framer-motion";
import {
  AlertCircle,
  AlertTriangle,
  ArrowRight,
  BarChart3,
  Calendar,
  CalendarRange,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Circle,
  CircleDot,
  CloudUpload,
  FileUp,
  Info,
  Loader2,
  Lock,
  RefreshCw,
  Search,
  SlidersHorizontal,
  Trophy,
  X,
} from "lucide-react";
import {
  ALL_PLATFORMS,
  FEATURE_META,
  MAX_CONTESTS_PER_PLATFORM,
  MAX_FILE_SIZE_BYTES,
  MAX_TOTAL_CONTESTS,
  PLATFORM_META,
  formatDdMmYyyy,
  formatFileSize,
  getContestSelectionKey,
  getTodayIst,
  shiftDateStr,
} from "../constants";
import { PlatformBadge } from "./StatusChip";

const FEATURE_ORDER = ["contest", "particular-date", "date-range", "ranking"];

function FeatureIcon({ id, className }) {
  if (id === "contest") return <Trophy className={className} aria-hidden="true" />;
  if (id === "particular-date") return <Calendar className={className} aria-hidden="true" />;
  if (id === "date-range") return <CalendarRange className={className} aria-hidden="true" />;
  return <BarChart3 className={className} aria-hidden="true" />;
}

export function UploadSetupView({
  selectedPlatforms,
  onTogglePlatform,
  selectedFeature,
  onSelectFeature,
  selectedFile,
  onSelectFile,
  onClearFile,
  uploading,
  reparsing,
  uploadError,
  preview,
  activeJobId,
  unparsedSelected,
  onReparse,
  onContinue,
  // Contextual parameters (independent per-platform multi-contest state)
  contestDateByPlatform = {},
  onChangeContestDate,
  searchingByPlatform = {},
  foundContestsByPlatform = {},
  hasSearchedByPlatform = {},
  selectedContestsByPlatform = {},
  contestLookupErrorByPlatform = {},
  contestLimitError = "",
  contestError,
  expandedPlatform = "",
  onToggleExpandPlatform,
  onFindContestsForPlatform,
  onToggleContestSelection,
  onRemoveSelectedContest,
  singleDate,
  setSingleDate,
  rangeStart,
  setRangeStart,
  rangeEnd,
  setRangeEnd,
  rankingMetric,
  setRankingMetric,
  rankingStartDate,
  setRankingStartDate,
  rankingEndDate,
  setRankingEndDate,
  onSelectCodeforcesOnly,
}) {
  const [dragging, setDragging] = useState(false);
  const leftColRef = useRef(null);
  const [rightCardMaxHeight, setRightCardMaxHeight] = useState(null);

  useEffect(() => {
    const mq = window.matchMedia("(min-width: 1024px)");

    function updateHeight() {
      if (!mq.matches) {
        setRightCardMaxHeight("70dvh");
        return;
      }
      const el = leftColRef.current;
      if (el) {
        setRightCardMaxHeight(`${Math.round(el.getBoundingClientRect().height)}px`);
      }
    }

    updateHeight();

    let ro;
    if (typeof ResizeObserver !== "undefined" && leftColRef.current) {
      ro = new ResizeObserver(updateHeight);
      ro.observe(leftColRef.current);
    }

    if (mq.addEventListener) mq.addEventListener("change", updateHeight);
    else mq.addListener(updateHeight);

    window.addEventListener("resize", updateHeight);
    return () => {
      if (ro) ro.disconnect();
      if (mq.removeEventListener) mq.removeEventListener("change", updateHeight);
      else mq.removeListener(updateHeight);
      window.removeEventListener("resize", updateHeight);
    };
  }, []);

  const hasCF = selectedPlatforms.includes("Codeforces");
  const isCfOnly = selectedPlatforms.length === 1 && selectedPlatforms[0] === "Codeforces";
  const otherSelected = selectedPlatforms.filter((p) => p !== "Codeforces");
  const todayIst = getTodayIst();
  const needsUpload = !preview || !activeJobId || unparsedSelected.length > 0;
  const studentCount = preview?.students?.length || 0;
  const tempDeleted = Boolean(preview && !activeJobId);

  function applyPreset(days, setStart, setEnd) {
    const end = getTodayIst();
    setStart(shiftDateStr(end, -(days - 1)));
    setEnd(end);
  }

  const totalSelectedContests = selectedPlatforms.reduce(
    (sum, p) => sum + (selectedContestsByPlatform[p]?.length || 0),
    0
  );

  function getContinueDisabledReason() {
    if (uploading || reparsing) return "";
    if (selectedPlatforms.length === 0) return "Select at least one platform";
    if (needsUpload && !selectedFile) return "Upload an .xlsx file first";

    if (selectedFeature === "contest") {
      if (selectedPlatforms.some((p) => Boolean(searchingByPlatform[p]))) return "Finding contests…";
      const missingPlatform = selectedPlatforms.find(
        (p) => (selectedContestsByPlatform[p]?.length || 0) === 0
      );
      if (missingPlatform) {
        return `Select a ${missingPlatform} contest`;
      }
      if (totalSelectedContests > MAX_TOTAL_CONTESTS) {
        return `Max ${MAX_TOTAL_CONTESTS} contests in total`;
      }
    }

    if (selectedFeature === "particular-date" && !singleDate) {
      return "Select an IST date";
    }

    if (selectedFeature === "date-range") {
      if (!rangeStart || !rangeEnd) return "Select From and To dates";
      if (rangeEnd < rangeStart) return "To date cannot be earlier than From date";
    }

    if (selectedFeature === "ranking" && rankingMetric === "SOLVED_DATE_RANGE" && isCfOnly) {
      if (!rankingStartDate || !rankingEndDate) return "Select From and To dates";
      if (rankingEndDate < rankingStartDate) return "To date cannot be earlier than From date";
    }

    return "";
  }

  const disabledReason = getContinueDisabledReason();
  const isBusy = uploading || reparsing;
  const isContinueDisabled = isBusy || Boolean(disabledReason);

  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col gap-6"
    >
      {/* Page Title */}
      <section className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
        <div>
          <h1 className="font-headline text-2xl sm:text-[28px] font-bold tracking-tight text-ink text-balance leading-tight">
            Upload Roster &amp; Configure Tracking
          </h1>
          <p className="mt-1 text-sm text-ink-muted max-w-prose">
            Import your student Excel sheet, choose the coding platforms to query, and select a tracking mode.
          </p>
        </div>
        <span className="cp-pill font-mono text-[11px] shrink-0 self-start sm:self-auto">
          .xlsx only &middot; max 2 MB &middot; 200 rows/sheet
        </span>
      </section>

      {/* Main 2-Column Grid (normal document flow; left column caps right card height via ResizeObserver) */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* Left Column: Card 1 Upload + Card 2 Platforms (determines max height of right card on desktop) */}
        <div ref={leftColRef} className="lg:col-span-7 min-w-0 flex flex-col gap-5">
          {/* Card 1: Upload Excel (.xlsx) */}
          <article className="cp-card flex flex-col gap-4">
            <header className="flex items-start justify-between gap-4">
              <div>
                <h2 className="font-title text-lg font-semibold text-ink">1. Upload Excel (.xlsx)</h2>
                <p className="mt-1 text-xs text-ink-muted">
                  Separate sheets (<code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">Codeforces</code>,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">LeetCode</code>,{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">CodeChef</code>) or one sheet with{" "}
                  <code className="rounded bg-surface-container px-1 py-0.5 font-mono text-[11px] text-ink">&lt;Platform&gt; ID</code> columns.
                </p>
              </div>
              <FileUp className="h-5 w-5 shrink-0 text-primary" aria-hidden="true" />
            </header>

            {/* Dropzone */}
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
                if (dropped) onSelectFile(dropped);
              }}
              className={`rounded-xl border-2 border-dashed p-7 text-center flex flex-col items-center justify-center gap-2 cursor-pointer transition-colors duration-150 focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary ${
                dragging
                  ? "border-primary bg-primary-tint"
                  : "border-outline-variant bg-surface-low hover:border-primary hover:bg-primary-tint/70"
              }`}
            >
              <span className="inline-flex h-12 w-12 items-center justify-center rounded-full bg-primary-tint text-primary">
                <CloudUpload className="h-6 w-6" aria-hidden="true" />
              </span>
              <div>
                <p className="text-sm font-semibold text-ink">Drop your .xlsx file here, or click to browse</p>
                <p className="mt-1 text-xs text-ink-muted">
                  Strict OOXML .xlsx up to {formatFileSize(MAX_FILE_SIZE_BYTES)} &middot; 5 uploads/min &middot; Auto-deleted on download
                </p>
              </div>
              <input
                id="excel-upload"
                type="file"
                accept=".xlsx"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) onSelectFile(file);
                  e.target.value = "";
                }}
                className="sr-only"
              />
            </label>

            {/* Attached Real File Pill */}
            {selectedFile || preview ? (
              <div className="rounded-xl border border-outline-variant bg-surface-low px-4 py-2.5 flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2.5 min-w-0">
                  <CheckCircle2
                    className={`h-5 w-5 shrink-0 ${preview && activeJobId ? "text-success" : "text-primary"}`}
                    aria-hidden="true"
                  />
                  <div className="min-w-0">
                    <p className="font-mono text-xs sm:text-sm font-medium text-ink truncate">
                      {selectedFile?.name || preview?.filename}
                    </p>
                    <p className="text-xs text-ink-muted tabular-nums">
                      {preview && activeJobId && (!selectedFile || selectedFile.name === preview.filename)
                        ? `${studentCount} students detected${selectedFile ? ` · ${formatFileSize(selectedFile.size)}` : ""}`
                        : selectedFile
                          ? `Ready to parse · ${formatFileSize(selectedFile.size)}`
                          : "Previous upload cleared from server"}
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-2 shrink-0">
                  {preview && activeJobId && unparsedSelected.length === 0 ? (
                    <span className="inline-flex items-center rounded-full bg-success-container px-2.5 py-0.5 text-xs font-semibold text-on-success-container">
                      Parsed
                    </span>
                  ) : tempDeleted ? (
                    <span className="inline-flex items-center rounded-full bg-warning-container px-2.5 py-0.5 text-xs font-semibold text-on-warning-container">
                      Re-upload needed
                    </span>
                  ) : (
                    <span className="inline-flex items-center rounded-full bg-info-container px-2.5 py-0.5 text-xs font-semibold text-on-info-container">
                      Pending
                    </span>
                  )}
                  {selectedFile && !uploading && !reparsing ? (
                    <button
                      type="button"
                      onClick={onClearFile}
                      aria-label="Remove selected file"
                      className="rounded-md p-1 text-ink-subtle hover:bg-surface-container hover:text-ink"
                    >
                      <X className="h-4 w-4" aria-hidden="true" />
                    </button>
                  ) : null}
                </div>
              </div>
            ) : null}

            {/* Real Upload Validation Error */}
            {uploadError ? (
              <div
                role="alert"
                className="flex items-start gap-2.5 rounded-xl border border-error/30 bg-error-container px-3.5 py-2.5 text-xs sm:text-sm text-on-error-container"
              >
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{uploadError}</span>
              </div>
            ) : null}
          </article>

          {/* Card 2: Select Platforms */}
          <article className="cp-card flex flex-col gap-4">
            <header className="flex items-start justify-between gap-4">
              <div>
                <h2 className="font-title text-lg font-semibold text-ink">2. Select Platforms</h2>
                <p className="mt-1 text-xs text-ink-muted">
                  Choose one or more competitive programming platforms to fetch.
                </p>
              </div>
              <span id="platform-count" className="text-xs font-semibold text-primary tabular-nums shrink-0">
                {selectedPlatforms.length} selected
              </span>
            </header>

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
              {ALL_PLATFORMS.map((platform) => {
                const meta = PLATFORM_META[platform];
                const isSelected = selectedPlatforms.includes(platform);

                return (
                  <button
                    key={platform}
                    type="button"
                    data-platform={platform}
                    aria-pressed={isSelected}
                    onClick={() => onTogglePlatform(platform)}
                    className={`platform-toggle rounded-xl p-4 text-left flex flex-col gap-2.5 transition-colors duration-150 cursor-pointer focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary ${
                      isSelected
                        ? "bg-primary-tint border-2 border-primary"
                        : "bg-surface-low border border-outline-variant hover:border-primary"
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <PlatformBadge platform={platform} />
                      {isSelected ? (
                        <CheckCircle2 className="h-5 w-5 shrink-0 text-primary" aria-hidden="true" />
                      ) : (
                        <Circle className="h-5 w-5 shrink-0 text-ink-subtle" aria-hidden="true" />
                      )}
                    </div>
                    <div>
                      <p
                        className={`text-xs font-medium ${
                          isSelected ? "text-on-primary-tint" : "text-ink-muted"
                        }`}
                      >
                        {meta.description}
                      </p>
                      <p className="mt-1 font-mono text-[11px] text-ink-subtle">{meta.pacing}</p>
                    </div>
                  </button>
                );
              })}
            </div>

            {preview && unparsedSelected.length > 0 ? (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-warning/30 bg-warning-container px-3.5 py-2.5 text-xs text-on-warning-container">
                <span className="flex items-center gap-2">
                  <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
                  <span>
                    <strong>{unparsedSelected.join(", ")}</strong> not parsed yet in the current upload.
                  </span>
                </span>
                {selectedFile ? (
                  <button
                    type="button"
                    disabled={reparsing}
                    onClick={onReparse}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-warning/40 bg-card px-2.5 py-1 font-semibold text-on-warning-container hover:bg-surface-low disabled:opacity-50"
                  >
                    <RefreshCw className={`h-3 w-3 ${reparsing ? "animate-spin" : ""}`} aria-hidden="true" />
                    <span>{reparsing ? "Re-parsing..." : "Re-parse"}</span>
                  </button>
                ) : null}
              </div>
            ) : null}
          </article>
        </div>

        {/* Right Column: Card 3 grows only with content up to left column height (70dvh when stacked) */}
        <div className="lg:col-span-5 flex flex-col min-w-0">
          <article
            style={rightCardMaxHeight ? { maxHeight: rightCardMaxHeight } : undefined}
            className="rounded-2xl border border-outline-variant bg-card shadow-card flex flex-col overflow-hidden"
          >
            {/* Card Body: (a) title + (b) feature cards fixed; (c) contest date/find fixed; (d) contest list scrolls */}
            <div className="px-4 sm:px-5 pt-4 pb-3 flex flex-col gap-2.5 flex-1 min-h-0 overflow-hidden">
              <header className="shrink-0 flex items-start justify-between gap-3">
                <div>
                  <h2 className="font-title text-lg font-semibold text-ink leading-tight">3. Select Feature</h2>
                  <p className="mt-0.5 text-xs text-ink-muted">
                    Pick the report mode you want to generate for this batch.
                  </p>
                </div>
                <SlidersHorizontal className="h-5 w-5 shrink-0 text-primary" aria-hidden="true" />
              </header>

              {/* (b) 2x2 Feature Cards: fixed (2x2 on mobile too so Contest panel stays generously visible) */}
              <div className="shrink-0 grid grid-cols-2 gap-2" role="radiogroup" aria-label="Tracking feature">
              {FEATURE_ORDER.map((featureId) => {
                const feat = FEATURE_META[featureId];
                const isLocked = feat.needsCodeforces && !hasCF;
                const isSelected = !isLocked && selectedFeature === featureId;

                if (isLocked) {
                  return (
                    <button
                      key={featureId}
                      type="button"
                      role="radio"
                      aria-checked="false"
                      aria-disabled="true"
                      disabled
                      data-feature={featureId}
                      title="Select Codeforces to unlock this feature"
                      className="feature-btn cp-locked-hatch rounded-xl p-2.5 text-left flex flex-col gap-0.5 select-none min-w-0"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <Lock className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                      </div>
                      <span className="font-title text-xs sm:text-sm font-semibold leading-tight mt-0.5">{feat.label}</span>
                      <span className="text-[11px] sm:text-xs leading-snug">Locked &middot; needs Codeforces</span>
                    </button>
                  );
                }

                return (
                  <button
                    key={featureId}
                    type="button"
                    role="radio"
                    aria-checked={isSelected}
                    data-feature={featureId}
                    onClick={() => onSelectFeature(featureId)}
                    className={`feature-btn rounded-xl p-2.5 text-left flex flex-col gap-0.5 transition-colors duration-150 cursor-pointer min-w-0 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary ${
                      isSelected
                        ? "bg-primary-tint border-2 border-primary"
                        : "bg-surface-low border border-outline-variant hover:border-primary"
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <FeatureIcon
                        id={featureId}
                        className={`h-4 w-4 ${isSelected ? "text-primary" : "text-ink-muted"}`}
                      />
                      {isSelected ? (
                        <CircleDot className="h-3.5 w-3.5 text-primary" aria-hidden="true" />
                      ) : (
                        <Circle className="h-3.5 w-3.5 text-ink-subtle" aria-hidden="true" />
                      )}
                    </div>
                    <span
                      className={`font-title text-xs sm:text-sm font-semibold leading-tight mt-0.5 ${
                        isSelected ? "text-on-primary-tint" : "text-ink"
                      }`}
                    >
                      {feat.label}
                    </span>
                    <span
                      className={`text-[11px] sm:text-xs leading-snug ${
                        isSelected ? "text-on-primary-tint/90" : "text-ink-muted"
                      }`}
                    >
                      {feat.description}
                    </span>
                  </button>
                );
              })}
            </div>

            {/* Contextual Parameter Box */}
            <div
              className={`rounded-xl border border-outline-variant bg-surface-low p-3 flex flex-col flex-1 min-h-0 ${
                selectedFeature === "contest" ? "overflow-hidden" : "cp-scroll overflow-y-auto"
              }`}
            >
              {selectedFeature === "contest" ? (
                <div className="flex flex-col flex-1 min-h-0 gap-2 overflow-hidden">
                  {/* (c) Fixed summary header inside contest box */}
                  <div className="shrink-0 flex items-center justify-between gap-2 text-xs">
                    <span className="font-semibold text-ink">Contests per Platform</span>
                    <span
                      className={`font-mono text-[11px] font-semibold tabular-nums ${
                        totalSelectedContests > MAX_TOTAL_CONTESTS
                          ? "text-error"
                          : totalSelectedContests > 0
                            ? "text-primary"
                            : "text-ink-subtle"
                      }`}
                    >
                      {totalSelectedContests} / {MAX_TOTAL_CONTESTS} selected
                    </span>
                  </div>

                  {contestLimitError ? (
                    <p
                      role="alert"
                      className="shrink-0 rounded-lg border border-warning/40 bg-warning-container px-2.5 py-1.5 text-[11px] font-medium text-on-warning-container"
                    >
                      {contestLimitError}
                    </p>
                  ) : null}

                  {contestError ? (
                    <p
                      role="alert"
                      className="shrink-0 rounded-lg bg-error-container px-2.5 py-1.5 text-[11px] text-on-error-container"
                    >
                      {contestError}
                    </p>
                  ) : null}

                  {/* (d) Collapsible per-platform contest blocks: ONLY scrolling area */}
                  <div className="cp-scroll flex-1 min-h-0 overflow-y-auto pr-1 pt-0.5 pb-1">
                    {selectedPlatforms.length === 0 ? (
                      <p className="text-xs text-ink-subtle">
                        Select at least one platform to choose contests.
                      </p>
                    ) : (
                      <div className="space-y-2">
                        {selectedPlatforms.map((platform) => {
                          const isExpanded = expandedPlatform === platform;
                          const isLoading = Boolean(searchingByPlatform[platform]);
                          const platformDate = contestDateByPlatform[platform] || todayIst;
                          const foundList = foundContestsByPlatform[platform] || [];
                          const hasSearched = Boolean(hasSearchedByPlatform[platform]);
                          const lookupErr = contestLookupErrorByPlatform[platform] || "";
                          const ticked = selectedContestsByPlatform[platform] || [];
                          const tickedKeys = new Set(ticked.map((c) => getContestSelectionKey(c)));

                          return (
                            <div
                              key={platform}
                              className="rounded-lg border border-outline-variant bg-card overflow-hidden"
                            >
                              {/* Compact single-line header */}
                              <div className="flex items-center justify-between gap-2 px-2.5 py-2">
                                <button
                                  type="button"
                                  aria-expanded={isExpanded}
                                  onClick={() => onToggleExpandPlatform(platform)}
                                  className="flex min-w-0 flex-1 items-center justify-between gap-2 text-left focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary rounded"
                                >
                                  <span className="text-xs font-semibold text-ink truncate">{platform}</span>
                                  <span className="flex items-center gap-1.5 shrink-0">
                                    <span
                                      className={`font-mono text-[11px] font-semibold tabular-nums ${
                                        ticked.length >= MAX_CONTESTS_PER_PLATFORM
                                          ? "text-warning"
                                          : ticked.length > 0
                                            ? "text-success"
                                            : "text-ink-subtle"
                                      }`}
                                    >
                                      Selected contests: {ticked.length}
                                    </span>
                                    {isExpanded ? (
                                      <ChevronUp className="h-3.5 w-3.5 text-ink-subtle" aria-hidden="true" />
                                    ) : (
                                      <ChevronDown className="h-3.5 w-3.5 text-ink-subtle" aria-hidden="true" />
                                    )}
                                  </span>
                                </button>
                              </div>

                              {/* Removable chips for ticked contests (persist across date searches & collapse) */}
                              {ticked.length > 0 ? (
                                <div className="flex flex-wrap gap-1 px-2.5 pb-2">
                                  {ticked.map((sel) => {
                                    const key = getContestSelectionKey(sel);
                                    const shortDate = formatDdMmYyyy(sel.contestDate);
                                    const chipLabel = shortDate ? `${sel.contestTitle} · ${shortDate}` : sel.contestTitle;
                                    const fullTitle = `${sel.contestTitle}${sel.startIst ? ` (${sel.startIst})` : shortDate ? ` (${shortDate})` : ""}`;
                                    return (
                                      <span
                                        key={key}
                                        title={fullTitle}
                                        className="inline-flex max-w-full items-center gap-1 rounded-full border border-primary/30 bg-primary-tint px-2 py-0.5 text-[10px] font-semibold text-on-primary-tint"
                                      >
                                        <span className="truncate max-w-[185px]">{chipLabel}</span>
                                        <button
                                          type="button"
                                          aria-label={`Remove ${sel.contestTitle}`}
                                          onClick={() => onRemoveSelectedContest(platform, key)}
                                          className="shrink-0 rounded-full p-0.5 hover:bg-primary/15"
                                        >
                                          <X className="h-2.5 w-2.5" aria-hidden="true" />
                                        </button>
                                      </span>
                                    );
                                  })}
                                </div>
                              ) : null}

                              {/* Expanded body: independent date + Find button + checkbox list */}
                              {isExpanded ? (
                                <div className="border-t border-outline-variant/70 bg-surface-low/60 px-2.5 py-2 space-y-2">
                                  <div className="flex items-end gap-2">
                                    <div className="min-w-0 flex-1">
                                      <label
                                        htmlFor={`contest-date-${platform.toLowerCase()}`}
                                        className="mb-1 block text-[10px] font-semibold uppercase tracking-wide text-ink-muted"
                                      >
                                        {platform} Date (IST)
                                      </label>
                                      <input
                                        id={`contest-date-${platform.toLowerCase()}`}
                                        type="date"
                                        value={platformDate}
                                        onChange={(e) => onChangeContestDate(platform, e.target.value)}
                                        className="cp-input w-full py-1 text-xs"
                                      />
                                    </div>
                                    <button
                                      type="button"
                                      disabled={isLoading || !platformDate}
                                      onClick={() => onFindContestsForPlatform(platform)}
                                      className="cp-btn-secondary py-1.5 px-2.5 text-xs shrink-0"
                                    >
                                      {isLoading ? (
                                        <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
                                      ) : (
                                        <Search className="h-3.5 w-3.5" aria-hidden="true" />
                                      )}
                                      <span>{isLoading ? "Finding" : "Find"}</span>
                                    </button>
                                  </div>

                                  {isLoading ? (
                                    <p className="text-[11px] text-ink-muted">Checking {platform} contests…</p>
                                  ) : lookupErr ? (
                                    <p className="text-[11px] text-error break-words" title={lookupErr}>
                                      {lookupErr}
                                    </p>
                                  ) : !hasSearched ? (
                                    <p className="text-[11px] text-ink-subtle">
                                      Pick an IST date and click <strong>Find</strong>. Search more dates to add multiple contests.
                                    </p>
                                  ) : foundList.length === 0 ? (
                                    <p className="text-[11px] text-ink-subtle">No contests on this date</p>
                                  ) : (
                                    <ul className="space-y-1">
                                      {foundList.map((raw) => {
                                        const rawKey =
                                          platform === "Codeforces"
                                            ? String(raw.id)
                                            : platform === "LeetCode"
                                              ? raw.titleSlug
                                              : raw.code;
                                        const label = platform === "LeetCode" ? raw.title : raw.name;
                                        const checked = tickedKeys.has(rawKey);
                                        const fullTooltip = `${label}${raw.startTimeIst ? ` (${raw.startTimeIst})` : ""}`;
                                        return (
                                          <li key={rawKey}>
                                            <label
                                              title={fullTooltip}
                                              className={`flex items-start gap-2 rounded-md border px-2 py-1.5 text-xs cursor-pointer transition ${
                                                checked
                                                  ? "border-primary/50 bg-primary-tint/70 text-ink"
                                                  : "border-outline-variant bg-card text-ink-muted hover:border-primary/60 hover:text-ink"
                                              }`}
                                            >
                                              <input
                                                type="checkbox"
                                                checked={checked}
                                                onChange={() => onToggleContestSelection(platform, raw, platformDate)}
                                                className="mt-0.5 h-3.5 w-3.5 rounded accent-primary shrink-0"
                                              />
                                              <span className="min-w-0 flex-1">
                                                <span className="block truncate font-medium text-ink">{label}</span>
                                                {raw.startTimeIst ? (
                                                  <span className="block truncate font-mono text-[10px] text-ink-subtle">
                                                    {raw.startTimeIst}
                                                  </span>
                                                ) : null}
                                              </span>
                                            </label>
                                          </li>
                                        );
                                      })}
                                    </ul>
                                  )}
                                </div>
                              ) : null}
                            </div>
                          );
                        })}
                      </div>
                    )}
                  </div>
                </div>
              ) : null}

              {selectedFeature === "particular-date" ? (
                <div className="space-y-2.5">
                  <div className="flex items-center justify-between gap-2">
                    <label htmlFor="single-date" className="text-xs font-semibold text-ink">
                      Select Date (IST)
                    </label>
                    {otherSelected.length > 0 ? (
                      <span className="rounded-full bg-info-container px-2 py-0.5 text-[10px] font-semibold text-on-info-container">
                        CF only &middot; skips {otherSelected.join(" / ")}
                      </span>
                    ) : null}
                  </div>
                  <input
                    id="single-date"
                    type="date"
                    value={singleDate}
                    max={todayIst}
                    onChange={(e) => setSingleDate(e.target.value)}
                    className="cp-input w-full"
                  />
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => setSingleDate(shiftDateStr(singleDate || todayIst, -1))}
                      className="rounded-lg border border-outline-variant bg-card px-2.5 py-1 text-xs font-medium text-ink-muted hover:border-primary hover:text-primary"
                    >
                      Previous day
                    </button>
                    <button
                      type="button"
                      onClick={() => setSingleDate(todayIst)}
                      className="rounded-lg border border-outline-variant bg-card px-2.5 py-1 text-xs font-medium text-ink-muted hover:border-primary hover:text-primary"
                    >
                      Today
                    </button>
                  </div>
                </div>
              ) : null}

              {selectedFeature === "date-range" ? (
                <div className="space-y-2.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-ink">IST Date Window</span>
                    {otherSelected.length > 0 ? (
                      <span className="rounded-full bg-info-container px-2 py-0.5 text-[10px] font-semibold text-on-info-container">
                        CF only &middot; skips {otherSelected.join(" / ")}
                      </span>
                    ) : null}
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                    <div>
                      <label htmlFor="start-date" className="mb-1 block text-xs font-medium text-ink-muted">
                        From
                      </label>
                      <input
                        id="start-date"
                        type="date"
                        value={rangeStart}
                        max={todayIst}
                        onChange={(e) => setRangeStart(e.target.value)}
                        className="cp-input w-full"
                      />
                    </div>
                    <div>
                      <label htmlFor="end-date" className="mb-1 block text-xs font-medium text-ink-muted">
                        To
                      </label>
                      <input
                        id="end-date"
                        type="date"
                        value={rangeEnd}
                        max={todayIst}
                        onChange={(e) => setRangeEnd(e.target.value)}
                        className="cp-input w-full"
                      />
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {[7, 30, 90].map((d) => (
                      <button
                        key={d}
                        type="button"
                        onClick={() => applyPreset(d, setRangeStart, setRangeEnd)}
                        className="rounded-full border border-outline-variant bg-card px-2.5 py-1 text-[11px] font-semibold text-ink-muted hover:border-primary hover:text-primary"
                      >
                        Last {d}d
                      </button>
                    ))}
                  </div>
                </div>
              ) : null}

              {selectedFeature === "ranking" ? (
                <div className="space-y-3">
                  <div className="flex items-start gap-2">
                    <Info className="mt-0.5 h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                    <p className="text-xs text-ink-muted">
                      Ranks students by Register Number across selected platforms (Rating scaled to 100 and averaged; failed cells show Incomplete, never 0).
                    </p>
                  </div>

                  <div className="flex flex-wrap gap-1.5">
                    {[
                      { id: "RATING", label: "Rating (/100)" },
                      { id: "SOLVED_ALL_TIME", label: "All-time solved" },
                      { id: "SOLVED_DATE_RANGE", label: "Date range solved", locked: !isCfOnly },
                    ].map((opt) => {
                      if (opt.locked) {
                        return (
                          <button
                            key={opt.id}
                            type="button"
                            disabled
                            title="Date range solved ranking is supported for Codeforces only"
                            className="cp-locked-hatch inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-[11px] font-semibold"
                          >
                            <Lock className="h-3 w-3" aria-hidden="true" />
                            <span>{opt.label}</span>
                          </button>
                        );
                      }
                      const active = rankingMetric === opt.id;
                      return (
                        <button
                          key={opt.id}
                          type="button"
                          onClick={() => setRankingMetric(opt.id)}
                          className={`rounded-lg border px-2.5 py-1.5 text-[11px] font-semibold transition ${
                            active
                              ? "border-primary bg-primary text-on-primary"
                              : "border-outline-variant bg-card text-ink-muted hover:border-primary hover:text-ink"
                          }`}
                        >
                          {opt.label}
                        </button>
                      );
                    })}
                  </div>

                  {!isCfOnly && hasCF ? (
                    <button
                      type="button"
                      onClick={onSelectCodeforcesOnly}
                      className="text-[11px] font-semibold text-primary hover:underline"
                    >
                      Switch to Codeforces only to unlock Date range solved
                    </button>
                  ) : null}

                  {rankingMetric === "SOLVED_DATE_RANGE" && isCfOnly ? (
                    <div className="grid grid-cols-2 gap-2">
                      <div>
                        <label htmlFor="setup-rank-start" className="mb-1 block text-[11px] font-medium text-ink-muted">
                          From (IST)
                        </label>
                        <input
                          id="setup-rank-start"
                          type="date"
                          value={rankingStartDate}
                          max={todayIst}
                          onChange={(e) => setRankingStartDate(e.target.value)}
                          className="cp-input w-full text-xs py-1.5"
                        />
                      </div>
                      <div>
                        <label htmlFor="setup-rank-end" className="mb-1 block text-[11px] font-medium text-ink-muted">
                          To (IST)
                        </label>
                        <input
                          id="setup-rank-end"
                          type="date"
                          value={rankingEndDate}
                          max={todayIst}
                          onChange={(e) => setRankingEndDate(e.target.value)}
                          className="cp-input w-full text-xs py-1.5"
                        />
                      </div>
                    </div>
                  ) : null}
                </div>
              ) : null}
            </div>
            </div>

            {/* (e) Card Footer: button + short reason text, fixed at bottom of card */}
            <footer className="shrink-0 border-t border-outline-variant bg-card px-4 sm:px-5 py-3">
              <div className="flex flex-col-reverse gap-1.5 sm:flex-row sm:items-center sm:justify-end sm:gap-3">
                {disabledReason ? (
                  <p
                    aria-live="polite"
                    className="text-center sm:text-right text-xs font-medium text-ink-muted"
                  >
                    {disabledReason}
                  </p>
                ) : null}
                <button
                  type="button"
                  disabled={isContinueDisabled}
                  onClick={onContinue}
                  className="cp-btn-primary w-full sm:w-auto shrink-0"
                >
                  <span>
                    {isBusy
                      ? "Uploading & Parsing..."
                      : needsUpload
                        ? "Upload & Continue to Preview & Progress"
                        : "Continue to Preview & Progress"}
                  </span>
                  <ArrowRight className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
            </footer>
          </article>
        </div>
      </div>
    </motion.div>
  );
}
