import { useEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, motion, useAnimationControls, useReducedMotion } from "framer-motion";
import {
  AlertCircle,
  CloudUpload,
  FileSpreadsheet,
  RotateCcw,
  X,
} from "lucide-react";
import { formatFileSize } from "../constants";

const SPRING_SNAP = { type: "spring", stiffness: 420, damping: 28 };
const SPRING_CARD = { type: "spring", stiffness: 360, damping: 24 };

const PARTICLES = [
  { id: 0, x: -34, delay: 0.0, size: 5, dur: 1.15 },
  { id: 1, x: -20, delay: 0.25, size: 4, dur: 1.0 },
  { id: 2, x: -7, delay: 0.48, size: 5, dur: 1.25 },
  { id: 3, x: 6, delay: 0.14, size: 4, dur: 1.1 },
  { id: 4, x: 19, delay: 0.36, size: 5, dur: 1.05 },
  { id: 5, x: 32, delay: 0.58, size: 4, dur: 1.2 },
  { id: 6, x: 0, delay: 0.72, size: 3.5, dur: 0.95 },
];

const CONFETTI_DOTS = [
  { id: 0, angle: 0, dist: 48, color: "#2563EB", size: 6 },
  { id: 1, angle: 30, dist: 56, color: "#16A34A", size: 5 },
  { id: 2, angle: 62, dist: 46, color: "#F59E0B", size: 6 },
  { id: 3, angle: 95, dist: 52, color: "#EC4899", size: 5 },
  { id: 4, angle: 128, dist: 50, color: "#0EA5E9", size: 6 },
  { id: 5, angle: 158, dist: 58, color: "#8B5CF6", size: 5 },
  { id: 6, angle: 185, dist: 46, color: "#16A34A", size: 6 },
  { id: 7, angle: 215, dist: 54, color: "#2563EB", size: 5 },
  { id: 8, angle: 245, dist: 48, color: "#F59E0B", size: 6 },
  { id: 9, angle: 278, dist: 56, color: "#EF4444", size: 5 },
  { id: 10, angle: 308, dist: 49, color: "#0EA5E9", size: 6 },
  { id: 11, angle: 335, dist: 55, color: "#8B5CF6", size: 5 },
];

export function AnimatedUploadZone({
  selectedFile,
  preview,
  activeJobId,
  unparsedSelected = [],
  uploading = false,
  uploadProgress = 0,
  uploadError = "",
  onSelectFile,
  onClearFile,
  onRetry,
  onDismissError,
}) {
  const prefersReduced = useReducedMotion();
  const inputRef = useRef(null);
  const [dragging, setDragging] = useState(false);
  const dragDepthRef = useRef(0);
  const zoneControls = useAnimationControls();
  const prevStateRef = useRef("idle");
  const prevErrorRef = useRef("");
  const [confettiBurstId, setConfettiBurstId] = useState(0);

  const studentCount = preview?.students?.length || 0;
  const tempDeleted = Boolean(preview && !activeJobId);
  const isParsedSuccess = Boolean(
    preview &&
      activeJobId &&
      unparsedSelected.length === 0 &&
      (!selectedFile || selectedFile.name === preview.filename)
  );

  // Derive one of the 6 canonical states
  const zoneState = useMemo(() => {
    if (dragging) return "dragover";
    if (uploading) return "uploading";
    if (uploadError) return "error";
    if (isParsedSuccess) return "success";
    if (selectedFile || preview) return "selected";
    return "idle";
  }, [dragging, uploading, uploadError, isParsedSuccess, selectedFile, preview]);

  // Trigger shake on every new error message without unmounting the zone
  useEffect(() => {
    if (uploadError && uploadError !== prevErrorRef.current && !prefersReduced) {
      zoneControls.start({
        x: [0, -8, 8, -6, 6, -3, 3, 0],
        scale: 1,
        transition: { duration: 0.44, ease: "easeInOut" },
      });
    }
    prevErrorRef.current = uploadError;
  }, [uploadError, prefersReduced, zoneControls]);

  // Smoothly scale up on drag over and settle back otherwise
  useEffect(() => {
    if (prefersReduced) {
      zoneControls.set({ scale: 1, x: 0 });
      return;
    }
    if (zoneState === "dragover") {
      zoneControls.start({ scale: 1.02, x: 0, transition: SPRING_SNAP });
    } else if (zoneState !== "error") {
      zoneControls.start({ scale: 1, x: 0, transition: SPRING_SNAP });
    }
  }, [zoneState, prefersReduced, zoneControls]);

  // Trigger confetti burst when transitioning into success from uploading/selected
  useEffect(() => {
    if (zoneState === "success" && prevStateRef.current === "uploading") {
      setConfettiBurstId((id) => id + 1);
    }
    prevStateRef.current = zoneState;
  }, [zoneState]);

  const displayName = selectedFile?.name || preview?.filename || "";
  const displaySize = selectedFile ? formatFileSize(selectedFile.size) : "";
  const clampedPct = Math.min(100, Math.max(0, Math.round(uploadProgress)));

  function openPicker() {
    if (uploading) return;
    inputRef.current?.click();
  }

  function handleZoneKeyDown(e) {
    if (uploading) return;
    if (e.target !== e.currentTarget) return;
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      openPicker();
    }
  }

  function handleDragEnter(e) {
    e.preventDefault();
    e.stopPropagation();
    dragDepthRef.current += 1;
    setDragging(true);
  }

  function handleDragOver(e) {
    e.preventDefault();
    e.stopPropagation();
    if (!dragging) setDragging(true);
  }

  function handleDragLeave(e) {
    e.preventDefault();
    e.stopPropagation();
    dragDepthRef.current = Math.max(0, dragDepthRef.current - 1);
    if (dragDepthRef.current === 0) {
      setDragging(false);
    }
  }

  function handleDrop(e) {
    e.preventDefault();
    e.stopPropagation();
    dragDepthRef.current = 0;
    setDragging(false);
    const dropped = e.dataTransfer?.files?.[0];
    if (dropped) {
      onSelectFile(dropped);
    }
  }

  const containerStyleClass =
    zoneState === "dragover"
      ? "border-primary bg-primary-tint cp-upload-glow"
      : zoneState === "error"
        ? "border-error bg-error-container/45"
        : zoneState === "success"
          ? "border-success/70 bg-success-container/30 hover:border-success"
          : zoneState === "uploading"
            ? "border-primary/70 bg-primary-tint/60"
            : zoneState === "selected"
              ? "border-primary/50 bg-surface-low hover:border-primary hover:bg-primary-tint/40"
              : "border-outline-variant bg-surface-low hover:border-primary hover:bg-primary-tint/60";

  const statusPill = isParsedSuccess
    ? { label: "Parsed", cls: "bg-success-container text-on-success-container" }
    : tempDeleted
      ? { label: "Re-upload", cls: "bg-warning-container text-on-warning-container" }
      : { label: "Ready", cls: "bg-info-container text-on-info-container" };

  return (
    <div className="relative">
      <input
        ref={inputRef}
        id="excel-upload"
        type="file"
        accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,.csv"
        onChange={(e) => {
          const file = e.target.files?.[0];
          if (file) onSelectFile(file);
          e.target.value = "";
        }}
        className="sr-only"
      />

      <motion.div
        role="button"
        tabIndex={uploading ? -1 : 0}
        aria-label={
          zoneState === "uploading"
            ? `Uploading file, ${clampedPct} percent`
            : zoneState === "error"
              ? `Upload error: ${uploadError}. Press Enter to choose a file.`
              : zoneState === "success"
                ? `${displayName} parsed successfully. Press Enter to replace file.`
                : zoneState === "selected"
                  ? `${displayName} selected. Press Enter to replace file.`
                  : "Upload spreadsheet. Drop an .xlsx or .csv file here, or press Enter to browse."
        }
        aria-busy={uploading || undefined}
        data-upload-state={zoneState}
        onClick={(e) => {
          if (e.target.closest("button[data-zone-action]")) return;
          openPicker();
        }}
        onKeyDown={handleZoneKeyDown}
        onDragEnter={handleDragEnter}
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        onDrop={handleDrop}
        animate={zoneControls}
        initial={false}
        className={`relative h-[168px] w-full overflow-hidden rounded-xl border-2 border-dashed px-4 py-4 flex flex-col items-center justify-center text-center select-none transition-colors duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary ${
          uploading ? "cursor-wait" : "cursor-pointer"
        } ${containerStyleClass}`}
      >
        <AnimatePresence mode="wait" initial={false}>
          {/* 1. IDLE & 2. DRAG OVER */}
          {(zoneState === "idle" || zoneState === "dragover") && (
            <motion.div
              key="idle-or-drag"
              initial={prefersReduced ? false : { opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={prefersReduced ? { opacity: 0 } : { opacity: 0, y: -6, transition: { duration: 0.12 } }}
              transition={{ duration: 0.16, ease: [0.2, 0, 0, 1] }}
              className="flex flex-col items-center justify-center gap-2.5"
            >
              <motion.span
                animate={
                  prefersReduced
                    ? { y: 0, scale: 1 }
                    : zoneState === "dragover"
                      ? { y: -8, scale: 1.12 }
                      : { y: [0, -5, 0], scale: 1 }
                }
                transition={
                  zoneState === "dragover"
                    ? SPRING_SNAP
                    : { duration: 2.6, repeat: Infinity, ease: "easeInOut" }
                }
                className={`inline-flex h-12 w-12 items-center justify-center rounded-full transition-colors duration-150 ${
                  zoneState === "dragover"
                    ? "bg-primary text-on-primary shadow-md"
                    : "bg-primary-tint text-primary"
                }`}
              >
                <CloudUpload className="h-6 w-6" aria-hidden="true" />
              </motion.span>
              <p className="text-sm font-semibold text-ink">
                {zoneState === "dragover"
                  ? "Release to attach your file"
                  : "Drop your .xlsx file here, or click to browse"}
              </p>
            </motion.div>
          )}

          {/* 3. FILE DROPPED / SELECTED */}
          {zoneState === "selected" && (
            <motion.div
              key={`selected-${displayName}`}
              initial={prefersReduced ? false : { opacity: 0, y: -22, scale: 0.9 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={prefersReduced ? { opacity: 0 } : { opacity: 0, scale: 0.94, transition: { duration: 0.12 } }}
              transition={SPRING_CARD}
              className="flex w-full max-w-[440px] flex-col items-center gap-2.5"
            >
              <div className="flex w-full items-center gap-3 rounded-xl border border-outline-variant bg-card px-3.5 py-3 text-left shadow-sm">
                <span className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-primary-tint text-primary">
                  <FileSpreadsheet className="h-5 w-5" aria-hidden="true" />
                </span>
                <div className="min-w-0 flex-1">
                  <p className="truncate font-mono text-xs sm:text-sm font-semibold text-ink" title={displayName}>
                    {displayName}
                  </p>
                  <p className="mt-0.5 text-xs text-ink-muted tabular-nums">
                    {displaySize
                      ? `${displaySize} · Ready to parse`
                      : "Previous upload cleared from server"}
                  </p>
                </div>
                <span
                  className={`hidden sm:inline-flex shrink-0 items-center rounded-full px-2.5 py-0.5 text-[11px] font-semibold ${statusPill.cls}`}
                >
                  {statusPill.label}
                </span>
                {displayName && (
                  <button
                    type="button"
                    data-zone-action="remove"
                    aria-label="Remove selected file"
                    onClick={(e) => {
                      e.stopPropagation();
                      if (inputRef.current) inputRef.current.value = "";
                      onClearFile();
                    }}
                    className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-md text-ink-subtle transition-colors hover:bg-surface-container hover:text-ink focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary"
                  >
                    <X className="h-4 w-4" aria-hidden="true" />
                  </button>
                )}
              </div>
              <p className="text-[11px] font-medium text-ink-subtle">
                Click or drop another file to replace
              </p>
            </motion.div>
          )}

          {/* 4. UPLOADING */}
          {zoneState === "uploading" && (
            <motion.div
              key="uploading"
              initial={prefersReduced ? false : { opacity: 0, scale: 0.96 }}
              animate={{ opacity: 1, scale: 1 }}
              exit={prefersReduced ? { opacity: 0 } : { opacity: 0, scale: 0.96, transition: { duration: 0.12 } }}
              transition={{ duration: 0.16, ease: [0.2, 0, 0, 1] }}
              className="flex w-full max-w-[380px] flex-col items-center gap-3"
            >
              {/* Cloud icon with rising particles */}
              <div className="relative flex h-12 w-24 items-start justify-center">
                {!prefersReduced &&
                  PARTICLES.map((p) => (
                    <motion.span
                      key={p.id}
                      aria-hidden="true"
                      initial={{ y: 38, x: p.x, opacity: 0, scale: 0.5 }}
                      animate={{
                        y: [38, 12, -2],
                        x: [p.x, p.x * 0.45, 0],
                        opacity: [0, 0.9, 0],
                        scale: [0.55, 1, 0.4],
                      }}
                      transition={{
                        duration: p.dur,
                        repeat: Infinity,
                        delay: p.delay,
                        ease: "easeOut",
                      }}
                      style={{ width: p.size, height: p.size }}
                      className="pointer-events-none absolute top-2 rounded-full bg-primary"
                    />
                  ))}
                <motion.span
                  animate={prefersReduced ? {} : { y: [0, -2.5, 0] }}
                  transition={{ duration: 1.2, repeat: Infinity, ease: "easeInOut" }}
                  className="relative z-10 inline-flex h-11 w-11 items-center justify-center rounded-full bg-primary text-on-primary shadow-sm"
                >
                  <CloudUpload className="h-5 w-5" aria-hidden="true" />
                </motion.span>
              </div>

              {/* Progress bar + percentage counter */}
              <div className="w-full space-y-1.5">
                <div
                  role="progressbar"
                  aria-valuenow={clampedPct}
                  aria-valuemin={0}
                  aria-valuemax={100}
                  aria-label="Upload progress"
                  className="h-2.5 w-full overflow-hidden rounded-full bg-surface-high"
                >
                  <motion.div
                    initial={{ width: "0%" }}
                    animate={{ width: `${Math.max(4, clampedPct)}%` }}
                    transition={{ type: "spring", stiffness: 180, damping: 24 }}
                    className="h-full rounded-full bg-primary"
                  />
                </div>
                <div className="flex items-center justify-between gap-2 text-xs">
                  <span className="truncate font-mono text-ink-muted" title={displayName}>
                    {clampedPct >= 92 && clampedPct < 100
                      ? "Processing file..."
                      : displayName || "Uploading workbook…"}
                  </span>
                  <span className="shrink-0 font-mono font-bold text-primary tabular-nums">
                    {clampedPct >= 92 && clampedPct < 100 ? "…" : `${clampedPct}%`}
                  </span>
                </div>
              </div>
            </motion.div>
          )}

          {/* 5. SUCCESS: morphs bar into circle, checkmark draws, brief confetti */}
          {zoneState === "success" && (
            <motion.div
              key="success"
              initial={prefersReduced ? false : { opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: 0.16 }}
              className="flex w-full max-w-[420px] flex-col items-center gap-2.5"
            >
              <div className="relative flex h-12 w-12 items-center justify-center">
                {/* Confetti burst */}
                {!prefersReduced &&
                  confettiBurstId > 0 &&
                  CONFETTI_DOTS.map((dot) => {
                    const rad = (dot.angle * Math.PI) / 180;
                    const tx = Math.cos(rad) * dot.dist;
                    const ty = Math.sin(rad) * dot.dist;
                    return (
                      <motion.span
                        key={`${confettiBurstId}-${dot.id}`}
                        aria-hidden="true"
                        initial={{ x: 0, y: 0, opacity: 1, scale: 0.3 }}
                        animate={{
                          x: tx,
                          y: ty,
                          opacity: [1, 1, 0],
                          scale: [0.4, 1.15, 0.45],
                        }}
                        transition={{ duration: 0.72, delay: 0.24, ease: [0.16, 1, 0.3, 1] }}
                        style={{
                          width: dot.size,
                          height: dot.size,
                          backgroundColor: dot.color,
                        }}
                        className="pointer-events-none absolute rounded-full"
                      />
                    );
                  })}

                {/* Bar -> Circle morph */}
                <motion.div
                  initial={
                    prefersReduced
                      ? { width: 44, height: 44, borderRadius: 9999 }
                      : { width: 168, height: 10, borderRadius: 9999 }
                  }
                  animate={{ width: 44, height: 44, borderRadius: 9999 }}
                  transition={{ type: "spring", stiffness: 320, damping: 24 }}
                  className="flex shrink-0 items-center justify-center bg-success text-white shadow-sm"
                >
                  <svg
                    viewBox="0 0 24 24"
                    fill="none"
                    className="h-6 w-6"
                    aria-hidden="true"
                  >
                    <motion.path
                      d="M5 13l4.5 4.5L19 7"
                      stroke="currentColor"
                      strokeWidth={3}
                      strokeLinecap="round"
                      strokeLinejoin="round"
                      initial={prefersReduced ? { pathLength: 1 } : { pathLength: 0 }}
                      animate={{ pathLength: 1 }}
                      transition={{ duration: 0.34, delay: 0.16, ease: "easeOut" }}
                    />
                  </svg>
                </motion.div>
              </div>

              <div className="flex w-full items-center justify-center gap-2 min-w-0">
                <p className="truncate font-mono text-xs sm:text-sm font-semibold text-ink" title={displayName}>
                  {displayName}
                </p>
                <span className="inline-flex shrink-0 items-center rounded-full bg-success-container px-2 py-0.5 text-[11px] font-semibold text-on-success-container">
                  Parsed
                </span>
                {displayName && (
                  <button
                    type="button"
                    data-zone-action="remove"
                    aria-label="Remove selected file"
                    onClick={(e) => {
                      e.stopPropagation();
                      if (inputRef.current) inputRef.current.value = "";
                      onClearFile();
                    }}
                    className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-ink-subtle transition-colors hover:bg-surface-container hover:text-ink focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary"
                  >
                    <X className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                )}
              </div>

              <p className="text-xs text-ink-muted tabular-nums">
                {studentCount} student{studentCount === 1 ? "" : "s"} detected
                {displaySize ? ` · ${displaySize}` : ""}
              </p>
            </motion.div>
          )}

          {/* 6. ERROR: red card, shake animation, Retry button */}
          {zoneState === "error" && (
            <motion.div
              key="error"
              initial={prefersReduced ? false : { opacity: 0, scale: 0.96 }}
              animate={{ opacity: 1, scale: 1 }}
              exit={{ opacity: 0, transition: { duration: 0.12 } }}
              transition={{ duration: 0.16 }}
              role="alert"
              className="flex w-full max-w-[440px] flex-col items-center gap-2.5"
            >
              <span className="inline-flex h-10 w-10 items-center justify-center rounded-full bg-error text-white shadow-sm">
                <AlertCircle className="h-5 w-5" aria-hidden="true" />
              </span>
              <p
                className="line-clamp-2 text-xs sm:text-sm font-semibold text-on-error-container leading-snug"
                title={uploadError}
              >
                {uploadError}
              </p>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  data-zone-action="retry"
                  onClick={(e) => {
                    e.stopPropagation();
                    if (selectedFile && onRetry) {
                      onRetry();
                    } else {
                      if (onDismissError) onDismissError();
                      openPicker();
                    }
                  }}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-error px-3.5 py-1.5 text-xs font-semibold text-white shadow-sm transition-opacity hover:opacity-90 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-error"
                >
                  <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Retry</span>
                </button>
                {onDismissError && (
                  <button
                    type="button"
                    data-zone-action="dismiss"
                    aria-label="Dismiss error"
                    onClick={(e) => {
                      e.stopPropagation();
                      onDismissError();
                    }}
                    className="inline-flex items-center rounded-lg border border-error/30 bg-card px-2.5 py-1.5 text-xs font-medium text-on-error-container transition-colors hover:bg-error-container focus-visible:outline focus-visible:outline-2 focus-visible:outline-error"
                  >
                    Dismiss
                  </button>
                )}
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </motion.div>

      <div className="sr-only" aria-live="polite">
        {zoneState === "uploading" ? `Uploading ${displayName}, ${clampedPct} percent.` : ""}
        {zoneState === "success" ? `${displayName} uploaded and parsed successfully.` : ""}
        {zoneState === "selected" ? `${displayName} selected and ready to upload.` : ""}
      </div>
    </div>
  );
}
