import codeforcesLogo from "./assets/codeforces.png";
import leetcodeLogo from "./assets/leetcode.png";
import codechefLogo from "./assets/codechef.png";

export const ALL_PLATFORMS = ["Codeforces", "LeetCode", "CodeChef"];

export const MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024; // 2 MB backend limit
export const MAX_CONTESTS_PER_PLATFORM = 10;
export const MAX_TOTAL_CONTESTS = 20;

export const PLATFORM_META = {
  Codeforces: {
    id: "Codeforces",
    short: "CF",
    logo: codeforcesLogo,
    logoClass: "h-4 w-7 object-cover rounded-sm shrink-0",
    description: "Ratings, contests & submissions",
    pacing: "2.1s per request",
    badgeClass: "bg-info-container text-on-info-container border-l-2 border-info",
    dotClass: "bg-info",
    barClass: "bg-info",
    textClass: "text-info",
  },
  LeetCode: {
    id: "LeetCode",
    short: "LC",
    logo: leetcodeLogo,
    logoClass: "h-4 w-4 object-cover rounded-sm shrink-0",
    description: "Contest rank & solved count",
    pacing: "1.0s per request",
    badgeClass: "bg-warning-container text-on-warning-container border-l-2 border-warning",
    dotClass: "bg-warning",
    barClass: "bg-warning",
    textClass: "text-warning",
  },
  CodeChef: {
    id: "CodeChef",
    short: "CC",
    logo: codechefLogo,
    logoClass: "h-4 w-auto max-w-[44px] object-contain rounded-sm shrink-0",
    description: "Star rating & Starters rank",
    pacing: "2.5s + 0.5s jitter",
    badgeClass: "bg-tertiary-container text-on-tertiary-container border-l-2 border-tertiary",
    dotClass: "bg-tertiary",
    barClass: "bg-tertiary",
    textClass: "text-tertiary",
  },
};

export const FEATURE_META = {
  contest: {
    id: "contest",
    label: "Contest",
    description: "One or more contests",
    needsCodeforces: false,
  },
  "particular-date": {
    id: "particular-date",
    label: "Particular Date",
    description: "Lab session submissions",
    needsCodeforces: true,
  },
  "date-range": {
    id: "date-range",
    label: "Date Range",
    description: "Weekly or monthly activity",
    needsCodeforces: true,
  },
  ranking: {
    id: "ranking",
    label: "Ranking",
    description: "Batch rating & solved rank",
    needsCodeforces: false,
  },
};

export const RATE_LIMIT_INFO = [
  { platform: "Codeforces", delay: "2.1s between requests", detail: "Full contest & IST date-range support" },
  { platform: "LeetCode", delay: "1.0s between requests", detail: "20-submission fallback marks Incomplete if cut off" },
  { platform: "CodeChef", delay: "2.5s + up to 0.5s jitter", detail: "Polite backoff: 10s / 30s / 60s + Retry-After" },
];

export function formatFileSize(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

/**
 * Returns today's date in IST (Asia/Kolkata) as YYYY-MM-DD.
 */
export function getTodayIst() {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Kolkata",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date());
  const y = parts.find((p) => p.type === "year")?.value || "2026";
  const m = parts.find((p) => p.type === "month")?.value || "01";
  const d = parts.find((p) => p.type === "day")?.value || "01";
  return `${y}-${m}-${d}`;
}

/**
 * Shifts a YYYY-MM-DD calendar date by deltaDays without timezone drift.
 */
export function shiftDateStr(dateStr, deltaDays) {
  if (!dateStr) return getTodayIst();
  const [y, m, d] = dateStr.split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + deltaDays));
  const yy = dt.getUTCFullYear();
  const mm = String(dt.getUTCMonth() + 1).padStart(2, "0");
  const dd = String(dt.getUTCDate()).padStart(2, "0");
  return `${yy}-${mm}-${dd}`;
}

export function formatDdMmYyyy(isoDate) {
  if (!isoDate) return "";
  const match = String(isoDate).trim().match(/^(\d{4})-(\d{2})-(\d{2})$/);
  return match ? `${match[3]}-${match[2]}-${match[1]}` : String(isoDate);
}

export function buildContestSelection(platform, rawContest, contestDate) {
  if (!rawContest) return null;
  const startSec = Number(rawContest.startTimeSeconds) || 0;
  const durationSec = Number(rawContest.durationSeconds) || 0;
  const endSec = startSec > 0 && durationSec > 0 ? startSec + durationSec : 0;
  const contestCode =
    platform === "Codeforces"
      ? String(rawContest.id)
      : platform === "LeetCode"
        ? String(rawContest.titleSlug || "")
        : String(rawContest.code || "");
  const contestTitle =
    platform === "LeetCode" ? String(rawContest.title || contestCode) : String(rawContest.name || contestCode);
  return {
    platform,
    contestCode,
    contestTitle,
    contestDate: contestDate || "",
    startTimeSeconds: startSec,
    endTimeSeconds: endSec,
    startIst: String(rawContest.startTimeIst || ""),
    endIst: "",
  };
}

export function getContestSelectionKey(selection) {
  if (!selection) return "";
  const code = String(selection.contestCode || "").trim();
  if (code) return code;
  const title = String(selection.contestTitle || "").trim();
  return selection.contestDate ? `${selection.contestDate}:${title}` : title;
}

export function classifyRowFilter(row) {
  const statusType = row?.statusType || "SUCCESS";
  if (statusType === "BLOCKED" || statusType === "TEMP_ERROR") return "blocked";
  if (statusType === "INVALID_USER") return "check";
  if (
    statusType === "INCOMPLETE" ||
    row?.problemsSolved === "Incomplete" ||
    row?.attended === "Incomplete" ||
    row?.problemsSolved === "Pending" ||
    row?.attended === "Pending"
  ) {
    return "incomplete";
  }
  if (row?.problemsSolved === "Error" || row?.attended === "Error") return "check";
  return "success";
}

export function getRetryableCount(task) {
  if (!task) return 0;
  if (typeof task.retryableCount === "number") return task.retryableCount;
  return (task.results || []).filter((r) => r.statusType === "BLOCKED" || r.statusType === "TEMP_ERROR").length;
}

/**
 * Enables Left/Right/Home/End keyboard navigation for ARIA tablists.
 */
export function handleTabKeyDown(event, items, currentId, onSelect) {
  const enabledItems = items.filter((item) => !item.disabled);
  const idx = enabledItems.findIndex((item) => item.id === currentId);
  if (idx < 0 || enabledItems.length === 0) return;

  let nextIdx = -1;
  if (event.key === "ArrowRight") nextIdx = (idx + 1) % enabledItems.length;
  else if (event.key === "ArrowLeft") nextIdx = (idx - 1 + enabledItems.length) % enabledItems.length;
  else if (event.key === "Home") nextIdx = 0;
  else if (event.key === "End") nextIdx = enabledItems.length - 1;
  else return;

  event.preventDefault();
  const next = enabledItems[nextIdx];
  onSelect(next.id);
  const parent = event.currentTarget.closest('[role="tablist"]');
  const btn = parent?.querySelector(`[data-tab-id="${next.id}"]`);
  btn?.focus();
}
