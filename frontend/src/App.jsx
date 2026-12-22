import { useEffect, useMemo, useRef, useState } from "react";
import { MotionConfig } from "framer-motion";
import {
  clearDownloadCache,
  deleteJob,
  downloadBlob,
  fetchJson,
  lookupContests,
  postJson,
  statelessDownloadBlob,
  uploadWorkbook,
} from "./api";
import { HomeView } from "./components/HomeView";
import { PreviewProgressView } from "./components/PreviewProgressView";
import { ResultsOverviewView } from "./components/ResultsOverviewView";
import { ServicesView } from "./components/ServicesView";
import { UploadSetupView } from "./components/UploadSetupView";
import { WorkflowHeader } from "./components/WorkflowHeader";
import {
  ALL_PLATFORMS,
  MAX_CONTESTS_PER_PLATFORM,
  MAX_FILE_SIZE_BYTES,
  MAX_TOTAL_CONTESTS,
  buildContestSelection,
  formatFileSize,
  getContestSelectionKey,
  getRetryableCount,
  getTodayIst,
  shiftDateStr,
} from "./constants";
import {
  cleanupLegacyBrowserUserData,
  clearSessionState,
  fileToSessionPayload,
  loadSessionState,
  saveSessionState,
  sessionPayloadToFile,
} from "./sessionState";

const EXPIRED_RELOAD_MESSAGE = "The server restarted or the run expired. Please upload again.";
const STORAGE_QUOTA_MESSAGE =
  "Browser session storage is full, so the latest data may not survive a page reload. Results are still kept in memory for this tab.";

const THEME_KEY = "cp-tracker-theme";

function getInitialTheme() {
  try {
    const saved = window.localStorage.getItem(THEME_KEY);
    if (saved === "light" || saved === "dark") return saved;
  } catch {
    // Ignore storage errors.
  }
  return "light";
}

function makeInitialDates() {
  const today = getTodayIst();
  return ALL_PLATFORMS.reduce((acc, p) => {
    acc[p] = today;
    return acc;
  }, {});
}

function sortContestSelections(list) {
  return [...list].sort((a, b) => {
    const diff = (Number(a.startTimeSeconds) || 0) - (Number(b.startTimeSeconds) || 0);
    if (diff !== 0) return diff;
    const dateDiff = String(a.contestDate || "").localeCompare(String(b.contestDate || ""));
    if (dateDiff !== 0) return dateDiff;
    return String(a.contestTitle || "").localeCompare(String(b.contestTitle || ""));
  });
}

export default function App() {
  const [theme, setTheme] = useState(getInitialTheme);
  const [activeStep, setActiveStep] = useState("home"); // home | services | upload | preview-progress | results
  const [selectedPlatforms, setSelectedPlatforms] = useState([]);
  const [selectedFeature, setSelectedFeature] = useState("contest"); // contest | particular-date | date-range | ranking
  const [activeRunType, setActiveRunType] = useState(null); // contest | particular-date | date-range | ranking
  const [resultsMode, setResultsMode] = useState("contest"); // contest | particular-date | date-range | ranking

  // Upload & parsed preview state
  const [selectedFile, setSelectedFile] = useState(null);
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [reparsing, setReparsing] = useState(false);
  const [uploadError, setUploadError] = useState("");
  const [preview, setPreview] = useState(null);
  const [activeJobId, setActiveJobId] = useState(null);
  const [downloadedTaskIds, setDownloadedTaskIds] = useState({});
  const [sessionExpiredMessage, setSessionExpiredMessage] = useState("");
  const [storageWarning, setStorageWarning] = useState("");
  const [uploadedFilePayload, setUploadedFilePayload] = useState(null);

  // Contest state (independent date, search, and multi-selection per platform)
  const [contestDateByPlatform, setContestDateByPlatform] = useState(makeInitialDates);
  const [searchingByPlatform, setSearchingByPlatform] = useState({});
  const [foundContestsByPlatform, setFoundContestsByPlatform] = useState({});
  const [hasSearchedByPlatform, setHasSearchedByPlatform] = useState({});
  const [selectedContestsByPlatform, setSelectedContestsByPlatform] = useState({});
  const [contestLookupErrorByPlatform, setContestLookupErrorByPlatform] = useState({});
  const [contestLimitError, setContestLimitError] = useState("");
  const [contestError, setContestError] = useState("");
  const [expandedPlatform, setExpandedPlatform] = useState("");
  const [contestTasks, setContestTasks] = useState({});
  const [contestRunningByPlatform, setContestRunningByPlatform] = useState({});
  const [contestDownloadingByPlatform, setContestDownloadingByPlatform] = useState({});
  const [allDownloading, setAllDownloading] = useState(false);
  const [checkingDuplicates, setCheckingDuplicates] = useState(false);
  const [duplicatePrompt, setDuplicatePrompt] = useState(null);
  const [downloadNotice, setDownloadNotice] = useState("");

  // Particular Date state (Codeforces only)
  const [singleDate, setSingleDate] = useState(getTodayIst);
  const [dateTask, setDateTask] = useState(null);
  const [dateRunning, setDateRunning] = useState(false);
  const [dateError, setDateError] = useState("");
  const [dateDownloading, setDateDownloading] = useState(false);

  // Date Range state (Codeforces only)
  const [rangeStart, setRangeStart] = useState(() => shiftDateStr(getTodayIst(), -6));
  const [rangeEnd, setRangeEnd] = useState(getTodayIst);
  const [rangeTask, setRangeTask] = useState(null);
  const [rangeRunning, setRangeRunning] = useState(false);
  const [rangeError, setRangeError] = useState("");
  const [rangeDownloading, setRangeDownloading] = useState(false);

  // Ranking state
  const [rankingPlatforms, setRankingPlatforms] = useState([]);
  const [rankingMetric, setRankingMetric] = useState("RATING");
  const [rankingStartDate, setRankingStartDate] = useState(() => shiftDateStr(getTodayIst(), -29));
  const [rankingEndDate, setRankingEndDate] = useState(getTodayIst);
  const [rankingTask, setRankingTask] = useState(null);
  const [rankingTasksByTab, setRankingTasksByTab] = useState({ rating: null, solved: null });
  const [activeRankingTab, setActiveRankingTab] = useState("rating");
  const [rankingRunning, setRankingRunning] = useState(false);
  const [rankingError, setRankingError] = useState("");
  const [rankingDownloading, setRankingDownloading] = useState(false);

  // Track the exact configuration signature of the last started fetch per mode
  const [lastRunSigByMode, setLastRunSigByMode] = useState({
    contest: "",
    "particular-date": "",
    "date-range": "",
    ranking: "",
  });

  // Polling timer refs
  const contestTimersRef = useRef({});
  const contestLookupSeqRef = useRef({});
  const selectedContestsRef = useRef({});
  const selectedPlatformsRef = useRef(selectedPlatforms);
  const dateTimerRef = useRef(null);
  const rangeTimerRef = useRef(null);
  const rankingTimerRef = useRef(null);
  const didRestoreSessionRef = useRef(false);
  const runGenerationRef = useRef(0);
  const restoredTaskIdsRef = useRef({
    contestTaskIds: {},
    dateTaskId: null,
    rangeTaskId: null,
    rankingTaskId: null,
    rankingTabTaskIds: { rating: null, solved: null },
  });

  useEffect(() => {
    selectedContestsRef.current = selectedContestsByPlatform;
  }, [selectedContestsByPlatform]);

  useEffect(() => {
    selectedPlatformsRef.current = selectedPlatforms;
  }, [selectedPlatforms]);

  useEffect(() => {
    const root = document.documentElement;
    root.classList.toggle("dark", theme === "dark");
    root.style.colorScheme = theme;
    try {
      window.localStorage.setItem(THEME_KEY, theme);
    } catch {
      // Ignore storage errors.
    }
  }, [theme]);

  function handleSessionExpired() {
    runGenerationRef.current += 1;
    stopAllPolling();
    clearSessionState();
    resetAllTasks();
    setPreview(null);
    setActiveJobId(null);
    setSelectedFile(null);
    setUploadedFilePayload(null);
    setStorageWarning("");
    setSessionExpiredMessage(EXPIRED_RELOAD_MESSAGE);
    setActiveStep("upload");
  }

  // Restore saved run state (including uploaded file & results) from sessionStorage on reload.
  useEffect(() => {
    if (didRestoreSessionRef.current) return;
    didRestoreSessionRef.current = true;
    cleanupLegacyBrowserUserData();
    const saved = loadSessionState();
    if (!saved) return;

    if (Array.isArray(saved.selectedPlatforms)) setSelectedPlatforms(saved.selectedPlatforms);
    if (saved.selectedFeature) setSelectedFeature(saved.selectedFeature);
    if (saved.activeRunType) setActiveRunType(saved.activeRunType);
    if (saved.resultsMode) setResultsMode(saved.resultsMode);
    if (saved.contestDateByPlatform && typeof saved.contestDateByPlatform === "object") {
      setContestDateByPlatform((prev) => ({ ...prev, ...saved.contestDateByPlatform }));
    }
    if (saved.selectedContestsByPlatform && typeof saved.selectedContestsByPlatform === "object") {
      selectedContestsRef.current = saved.selectedContestsByPlatform;
      setSelectedContestsByPlatform(saved.selectedContestsByPlatform);
    }
    if (saved.singleDate) setSingleDate(saved.singleDate);
    if (saved.rangeStart) setRangeStart(saved.rangeStart);
    if (saved.rangeEnd) setRangeEnd(saved.rangeEnd);
    if (Array.isArray(saved.rankingPlatforms)) setRankingPlatforms(saved.rankingPlatforms);
    if (saved.rankingMetric) setRankingMetric(saved.rankingMetric);
    if (saved.rankingStartDate) setRankingStartDate(saved.rankingStartDate);
    if (saved.rankingEndDate) setRankingEndDate(saved.rankingEndDate);
    if (saved.activeRankingTab) setActiveRankingTab(saved.activeRankingTab);
    if (saved.lastRunSigByMode && typeof saved.lastRunSigByMode === "object") {
      setLastRunSigByMode((prev) => ({ ...prev, ...saved.lastRunSigByMode }));
    }
    if (saved.uploadedFile && typeof saved.uploadedFile === "object") {
      setUploadedFilePayload(saved.uploadedFile);
      const restoredFile = sessionPayloadToFile(saved.uploadedFile);
      if (restoredFile) {
        setSelectedFile(restoredFile);
      }
    }
    if (saved.preview && typeof saved.preview === "object") {
      setPreview(saved.preview);
    }
    if (saved.jobId) {
      setActiveJobId(saved.jobId);
    }
    if (saved.activeStep) {
      setActiveStep(saved.activeStep);
    }

    // Restore saved fetched results immediately so completed runs need zero server calls on reload.
    const savedContestTasks =
      saved.contestTasks && typeof saved.contestTasks === "object" ? saved.contestTasks : {};
    if (Object.keys(savedContestTasks).length > 0) {
      setContestTasks(savedContestTasks);
    }
    if (saved.dateTask && typeof saved.dateTask === "object") {
      setDateTask(saved.dateTask);
    }
    if (saved.rangeTask && typeof saved.rangeTask === "object") {
      setRangeTask(saved.rangeTask);
    }
    if (saved.rankingTask && typeof saved.rankingTask === "object") {
      setRankingTask(saved.rankingTask);
    }
    if (saved.rankingTasksByTab && typeof saved.rankingTasksByTab === "object") {
      setRankingTasksByTab((prev) => ({ ...prev, ...saved.rankingTasksByTab }));
    }

    // Remember restored task IDs so an early save render before polling responds never wipes them.
    restoredTaskIdsRef.current = {
      contestTaskIds:
        saved.contestTaskIds && typeof saved.contestTaskIds === "object" ? { ...saved.contestTaskIds } : {},
      dateTaskId: saved.dateTaskId || null,
      rangeTaskId: saved.rangeTaskId || null,
      rankingTaskId: saved.rankingTaskId || null,
      rankingTabTaskIds: {
        rating: saved.rankingTabTaskIds?.rating || null,
        solved: saved.rankingTabTaskIds?.solved || null,
      },
    };

    const isDone = (taskObj) => taskObj && (taskObj.status === "COMPLETED" || taskObj.status === "FAILED");

    // Resume polling ONLY for tasks that have not finished yet.
    if (saved.contestTaskIds && typeof saved.contestTaskIds === "object") {
      Object.entries(saved.contestTaskIds).forEach(([platform, taskId]) => {
        if (taskId && !isDone(savedContestTasks[platform])) {
          setContestRunningByPlatform((prev) => ({ ...prev, [platform]: true }));
          pollContestTask(platform, taskId);
        }
      });
    }
    if (saved.dateTaskId && !isDone(saved.dateTask)) {
      setDateRunning(true);
      pollSimpleTask(saved.dateTaskId, setDateTask, setDateRunning, setDateError, dateTimerRef);
    }
    if (saved.rangeTaskId && !isDone(saved.rangeTask)) {
      setRangeRunning(true);
      pollSimpleTask(saved.rangeTaskId, setRangeTask, setRangeRunning, setRangeError, rangeTimerRef);
    }
    const ratingTid = saved.rankingTabTaskIds?.rating;
    const solvedTid = saved.rankingTabTaskIds?.solved;
    if (ratingTid && !isDone(saved.rankingTasksByTab?.rating)) {
      setRankingRunning(true);
      pollRankingTask(ratingTid, "rating");
    } else if (solvedTid && !isDone(saved.rankingTasksByTab?.solved)) {
      setRankingRunning(true);
      pollRankingTask(solvedTid, "solved");
    } else if (saved.rankingTaskId && !isDone(saved.rankingTask)) {
      setRankingRunning(true);
      pollRankingTask(saved.rankingTaskId, null);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Persist file, selections, preview rows, and fetched results to sessionStorage as each student is fetched.
  useEffect(() => {
    if (!didRestoreSessionRef.current) return;
    const hasSelections =
      selectedPlatforms.length > 0 ||
      Boolean(uploadedFilePayload) ||
      Boolean(activeJobId) ||
      Boolean(preview) ||
      Object.values(selectedContestsByPlatform).some((arr) => Array.isArray(arr) && arr.length > 0);
    if (!hasSelections && (activeStep === "home" || activeStep === "services")) {
      return;
    }

    const savedIds = restoredTaskIdsRef.current;
    const contestTaskIds = { ...(savedIds.contestTaskIds || {}) };
    Object.entries(contestTasks).forEach(([p, t]) => {
      if (t?.taskId) contestTaskIds[p] = t.taskId;
    });
    const resolvedDateTaskId = dateTask?.taskId || savedIds.dateTaskId || null;
    const resolvedRangeTaskId = rangeTask?.taskId || savedIds.rangeTaskId || null;
    const resolvedRankingTaskId = rankingTask?.taskId || savedIds.rankingTaskId || null;
    const resolvedRatingTabId = rankingTasksByTab?.rating?.taskId || savedIds.rankingTabTaskIds?.rating || null;
    const resolvedSolvedTabId = rankingTasksByTab?.solved?.taskId || savedIds.rankingTabTaskIds?.solved || null;

    restoredTaskIdsRef.current = {
      contestTaskIds,
      dateTaskId: resolvedDateTaskId,
      rangeTaskId: resolvedRangeTaskId,
      rankingTaskId: resolvedRankingTaskId,
      rankingTabTaskIds: {
        rating: resolvedRatingTabId,
        solved: resolvedSolvedTabId,
      },
    };

    const result = saveSessionState({
      jobId: activeJobId,
      activeStep,
      selectedFeature,
      activeRunType,
      resultsMode,
      selectedPlatforms,
      selectedContestsByPlatform,
      contestDateByPlatform,
      singleDate,
      rangeStart,
      rangeEnd,
      rankingPlatforms,
      rankingMetric,
      rankingStartDate,
      rankingEndDate,
      activeRankingTab,
      lastRunSigByMode,
      uploadedFile: uploadedFilePayload,
      preview,
      contestTasks,
      dateTask,
      rangeTask,
      rankingTask,
      rankingTasksByTab,
      contestTaskIds,
      dateTaskId: resolvedDateTaskId,
      rangeTaskId: resolvedRangeTaskId,
      rankingTaskId: resolvedRankingTaskId,
      rankingTabTaskIds: {
        rating: resolvedRatingTabId,
        solved: resolvedSolvedTabId,
      },
    });
    if (result.quotaExceeded) {
      setStorageWarning(STORAGE_QUOTA_MESSAGE);
    } else if (result.ok) {
      setStorageWarning("");
    }
  }, [
    activeJobId,
    activeStep,
    selectedFeature,
    activeRunType,
    resultsMode,
    selectedPlatforms,
    selectedContestsByPlatform,
    contestDateByPlatform,
    singleDate,
    rangeStart,
    rangeEnd,
    rankingPlatforms,
    rankingMetric,
    rankingStartDate,
    rankingEndDate,
    activeRankingTab,
    lastRunSigByMode,
    uploadedFilePayload,
    preview,
    contestTasks,
    dateTask,
    rangeTask,
    rankingTask,
    rankingTasksByTab,
  ]);

  useEffect(() => {
    return () => stopAllPolling();
  }, []);

  function stopContestTimer(platform) {
    if (contestTimersRef.current[platform]) {
      clearTimeout(contestTimersRef.current[platform]);
      delete contestTimersRef.current[platform];
    }
  }

  function stopAllPolling() {
    Object.keys(contestTimersRef.current).forEach((p) => stopContestTimer(p));
    if (dateTimerRef.current) {
      clearTimeout(dateTimerRef.current);
      dateTimerRef.current = null;
    }
    if (rangeTimerRef.current) {
      clearTimeout(rangeTimerRef.current);
      rangeTimerRef.current = null;
    }
    if (rankingTimerRef.current) {
      clearTimeout(rankingTimerRef.current);
      rankingTimerRef.current = null;
    }
  }

  function resetAllTasks() {
    clearDownloadCache();
    stopAllPolling();
    restoredTaskIdsRef.current = {
      contestTaskIds: {},
      dateTaskId: null,
      rangeTaskId: null,
      rankingTaskId: null,
      rankingTabTaskIds: { rating: null, solved: null },
    };
    setDownloadedTaskIds({});
    setActiveRunType(null);
    setContestError("");
    setContestLimitError("");
    setContestTasks({});
    setContestRunningByPlatform({});
    setContestDownloadingByPlatform({});
    setAllDownloading(false);
    setCheckingDuplicates(false);
    setDuplicatePrompt(null);
    setDownloadNotice("");
    setDateTask(null);
    setDateRunning(false);
    setDateError("");
    setDateDownloading(false);
    setRangeTask(null);
    setRangeRunning(false);
    setRangeError("");
    setRangeDownloading(false);
    setRankingTask(null);
    setRankingTasksByTab({ rating: null, solved: null });
    setActiveRankingTab("rating");
    setRankingRunning(false);
    setRankingError("");
    setRankingDownloading(false);
    setLastRunSigByMode({
      contest: "",
      "particular-date": "",
      "date-range": "",
      ranking: "",
    });
  }

  const parsedPlatforms = preview?.selectedPlatforms || [];
  const unparsedSelected = useMemo(() => {
    if (!preview) return [];
    return selectedPlatforms.filter((p) => !parsedPlatforms.includes(p));
  }, [preview, selectedPlatforms, parsedPlatforms]);

  const activeParsedPlatforms = useMemo(
    () => selectedPlatforms.filter((p) => parsedPlatforms.includes(p)),
    [selectedPlatforms, parsedPlatforms]
  );

  const hasAnyProgressTask = useMemo(
    () =>
      Object.keys(contestTasks).length > 0 ||
      Boolean(dateTask) ||
      Boolean(rangeTask) ||
      Boolean(rankingTask),
    [contestTasks, dateTask, rangeTask, rankingTask]
  );

  const hasAnyFetchResult = useMemo(() => {
    const contestDone = Object.values(contestTasks).some((t) => t?.status === "COMPLETED");
    const rankingDone =
      rankingTask?.status === "COMPLETED" ||
      rankingTasksByTab.rating?.status === "COMPLETED" ||
      rankingTasksByTab.solved?.status === "COMPLETED";
    return contestDone || dateTask?.status === "COMPLETED" || rangeTask?.status === "COMPLETED" || rankingDone;
  }, [contestTasks, dateTask, rangeTask, rankingTask, rankingTasksByTab]);

  const enabledSteps = useMemo(
    () => ({
      home: true,
      services: true,
      upload: true,
      "preview-progress": Boolean(preview),
      results: hasAnyFetchResult,
    }),
    [preview, hasAnyFetchResult]
  );

  const runningSteps = useMemo(
    () => ({
      home: false,
      services: false,
      upload: uploading || reparsing,
      "preview-progress":
        Object.values(contestRunningByPlatform).some(Boolean) ||
        dateRunning ||
        rangeRunning ||
        rankingRunning,
      results: false,
    }),
    [uploading, reparsing, contestRunningByPlatform, dateRunning, rangeRunning, rankingRunning]
  );

  function toggleTheme() {
    setTheme((prev) => (prev === "dark" ? "light" : "dark"));
  }

  function togglePlatform(platform) {
    setSelectedPlatforms((prev) => {
      const exists = prev.includes(platform);
      const next = exists ? prev.filter((p) => p !== platform) : [...prev, platform];

      // Auto-fallback if Codeforces is unchecked while a CF-only feature is selected
      if (!next.includes("Codeforces")) {
        setSelectedFeature((curr) =>
          curr === "particular-date" || curr === "date-range" ? "contest" : curr
        );
      }
      // Keep ranking metric valid
      if (!(next.length === 1 && next[0] === "Codeforces")) {
        setRankingMetric((curr) => (curr === "SOLVED_DATE_RANGE" ? "RATING" : curr));
      }
      if (preview) {
        setRankingPlatforms((curr) => {
          const validParsed = next.filter((p) => preview.selectedPlatforms.includes(p));
          if (exists) return curr.filter((p) => p !== platform);
          if (preview.selectedPlatforms.includes(platform) && !curr.includes(platform)) {
            return [...curr, platform];
          }
          return curr.filter((p) => validParsed.includes(p));
        });
      } else {
        setRankingPlatforms(next);
      }
      // Keep expanded platform pointing to a visible selected platform
      setExpandedPlatform((curr) => {
        if (!exists) return platform;
        if (curr === platform) return next[0] || "";
        return curr;
      });
      if (!exists) {
        setContestDateByPlatform((dates) => (dates[platform] ? dates : { ...dates, [platform]: getTodayIst() }));
      }
      return next;
    });
  }

  function handleSelectCodeforcesOnly() {
    setSelectedPlatforms(["Codeforces"]);
    if (preview && parsedPlatforms.includes("Codeforces")) {
      setRankingPlatforms(["Codeforces"]);
    } else if (!preview) {
      setRankingPlatforms(["Codeforces"]);
    }
  }

  function handleSelectFile(file) {
    setUploadError("");
    if (!file) return;
    if (!file.name.toLowerCase().endsWith(".xlsx")) {
      setSelectedFile(null);
      setUploadError(
        file.name.toLowerCase().endsWith(".csv")
          ? "Only strict OOXML .xlsx files are supported (.csv is rejected by the server)."
          : "Only strict OOXML .xlsx files are supported."
      );
      return;
    }
    if (file.size > MAX_FILE_SIZE_BYTES) {
      setSelectedFile(null);
      setUploadError(
        `File is ${formatFileSize(file.size)}, which exceeds the ${formatFileSize(MAX_FILE_SIZE_BYTES)} limit.`
      );
      return;
    }
    setSelectedFile(file);
    fileToSessionPayload(file).then((payload) => {
      if (payload) {
        setUploadedFilePayload(payload);
      }
    });
  }

  async function performUpload(file, platforms, isReparse = false, goToPreview = false) {
    setUploadError("");
    if (platforms.length === 0) {
      setUploadError("Please select at least one platform.");
      return false;
    }
    if (!file) {
      setUploadError("Please choose an .xlsx file first.");
      return false;
    }
    setUploadProgress(6);
    if (isReparse) setReparsing(true);
    else setUploading(true);

    // Smoothly advance indicator while the server parses the workbook
    let simTimer = window.setInterval(() => {
      setUploadProgress((curr) => (curr < 88 ? curr + Math.max(2, Math.round((88 - curr) * 0.22)) : curr));
    }, 120);

    try {
      stopAllPolling();
      await deleteJob(activeJobId);
      const data = await uploadWorkbook(file, platforms, {
        onProgress: (pct) => setUploadProgress((curr) => Math.max(curr, pct)),
      });
      window.clearInterval(simTimer);
      simTimer = null;
      setUploadProgress(100);
      setSessionExpiredMessage("");
      resetAllTasks();
      setPreview(data);
      setActiveJobId(data.jobId);
      setRankingPlatforms(data.selectedPlatforms || []);
      if (isReparse) setReparsing(false);
      else setUploading(false);
      if (goToPreview) {
        const reduced =
          typeof window !== "undefined" &&
          window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
        await new Promise((r) => setTimeout(r, reduced ? 200 : 950));
        setActiveStep("preview-progress");
      }
      return true;
    } catch (err) {
      if (simTimer) {
        window.clearInterval(simTimer);
        simTimer = null;
      }
      setUploadProgress(0);
      if (!isReparse) {
        runGenerationRef.current += 1;
        setPreview(null);
        setActiveJobId(null);
        setSelectedFile(null);
        setUploadedFilePayload(null);
      }
      setUploadError(err.message);
      return false;
    } finally {
      if (simTimer) window.clearInterval(simTimer);
      if (isReparse) setReparsing(false);
      else setUploading(false);
    }
  }

  function handleContinueFromUpload() {
    const needsUpload = !preview || !activeJobId || unparsedSelected.length > 0;
    if (needsUpload) {
      performUpload(selectedFile, selectedPlatforms, Boolean(preview && activeJobId), true);
    } else {
      setActiveStep("preview-progress");
    }
  }

  function handleReparse() {
    performUpload(selectedFile, selectedPlatforms, true, false);
  }

  async function handleBackToSetup() {
    const anyRunning =
      Object.values(contestRunningByPlatform).some(Boolean) ||
      dateRunning ||
      rangeRunning ||
      rankingRunning;
    if (anyRunning) {
      runGenerationRef.current += 1;
      stopAllPolling();
      const jobToDelete = activeJobId;
      resetAllTasks();
      setPreview(null);
      setActiveJobId(null);
      setSelectedFile(null);
      setUploadedFilePayload(null);
      if (jobToDelete) {
        await deleteJob(jobToDelete);
      }
    }
    setActiveStep("upload");
  }

  async function handleRemoveFile() {
    clearDownloadCache();
    runGenerationRef.current += 1;
    stopAllPolling();
    const jobToDelete = activeJobId;
    resetAllTasks();
    setPreview(null);
    setActiveJobId(null);
    setSelectedFile(null);
    setUploadedFilePayload(null);
    setUploadError("");
    setUploadProgress(0);
    setUploading(false);
    setReparsing(false);
    setSessionExpiredMessage("");
    setStorageWarning("");
    // Keep selectedPlatforms and selectedFeature intact; remove only file & derived state.
    if (jobToDelete) {
      await deleteJob(jobToDelete);
    }
  }

  async function handleClearSession() {
    runGenerationRef.current += 1;
    stopAllPolling();
    clearSessionState();
    setSessionExpiredMessage("");
    setStorageWarning("");
    await deleteJob(activeJobId);
    resetAllTasks();
    setPreview(null);
    setActiveJobId(null);
    setSelectedFile(null);
    setUploadedFilePayload(null);
    setContestDateByPlatform(makeInitialDates());
    setFoundContestsByPlatform({});
    setHasSearchedByPlatform({});
    selectedContestsRef.current = {};
    setSelectedContestsByPlatform({});
    setContestLookupErrorByPlatform({});
    setSearchingByPlatform({});
    setContestLimitError("");
    setExpandedPlatform("");
    contestLookupSeqRef.current = {};
    setUploadError("");
    setSelectedPlatforms([]);
    setSelectedFeature("contest");
    setRankingPlatforms([]);
    setActiveStep("upload");
  }

  function handleTempDeleted() {
    stopAllPolling();
    setContestRunningByPlatform({});
    setDateRunning(false);
    setRangeRunning(false);
    setRankingRunning(false);
    setActiveJobId(null);
  }

  function handleContestDateChangeForPlatform(platform, nextDate) {
    contestLookupSeqRef.current[platform] = (contestLookupSeqRef.current[platform] || 0) + 1;
    setContestDateByPlatform((prev) => ({ ...prev, [platform]: nextDate }));
    setContestError("");
    setContestLimitError("");
    setSearchingByPlatform((prev) => ({ ...prev, [platform]: false }));
    setFoundContestsByPlatform((prev) => {
      const next = { ...prev };
      delete next[platform];
      return next;
    });
    setHasSearchedByPlatform((prev) => ({ ...prev, [platform]: false }));
    setContestLookupErrorByPlatform((prev) => {
      const next = { ...prev };
      delete next[platform];
      return next;
    });
    // NOTE: intentionally keeps selectedContestsByPlatform[platform] so earlier ticked contests persist as chips!
  }

  function countTotalSelected(map) {
    return selectedPlatformsRef.current.reduce((sum, p) => sum + (map[p]?.length || 0), 0);
  }

  function addContestWithLimits(platform, selection) {
    if (!selection) return;
    const key = getContestSelectionKey(selection);
    const currentMap = selectedContestsRef.current || {};
    const existing = currentMap[platform] || [];
    if (existing.some((item) => getContestSelectionKey(item) === key)) {
      return;
    }
    if (existing.length >= MAX_CONTESTS_PER_PLATFORM) {
      setContestLimitError(
        `Maximum ${MAX_CONTESTS_PER_PLATFORM} contests allowed for ${platform}. Remove one to add another.`
      );
      return;
    }
    if (countTotalSelected(currentMap) >= MAX_TOTAL_CONTESTS) {
      setContestLimitError(
        `Maximum ${MAX_TOTAL_CONTESTS} contests allowed in total across all platforms. Remove one to add another.`
      );
      return;
    }
    const nextMap = {
      ...currentMap,
      [platform]: sortContestSelections([...existing, selection]),
    };
    selectedContestsRef.current = nextMap;
    setContestLimitError("");
    setSelectedContestsByPlatform(nextMap);
  }

  function handleToggleContestSelection(platform, rawContest, queryDate) {
    const selection = buildContestSelection(platform, rawContest, queryDate);
    if (!selection) return;
    const key = getContestSelectionKey(selection);
    const existing = (selectedContestsRef.current || {})[platform] || [];
    if (existing.some((item) => getContestSelectionKey(item) === key)) {
      handleRemoveSelectedContest(platform, key);
      return;
    }
    addContestWithLimits(platform, selection);
  }

  function handleRemoveSelectedContest(platform, contestKey) {
    const currentMap = selectedContestsRef.current || {};
    const nextMap = {
      ...currentMap,
      [platform]: (currentMap[platform] || []).filter((item) => getContestSelectionKey(item) !== contestKey),
    };
    selectedContestsRef.current = nextMap;
    setContestLimitError("");
    setSelectedContestsByPlatform(nextMap);
  }

  function handleToggleExpandPlatform(platform) {
    setExpandedPlatform((prev) => (prev === platform ? "" : platform));
  }

  // ---- Independent per-platform contest lookup ----
  function handleFindContestsForPlatform(platform) {
    setContestError("");
    setContestLimitError("");
    const queryDate = contestDateByPlatform[platform] || getTodayIst();
    if (!queryDate) {
      setContestLookupErrorByPlatform((prev) => ({ ...prev, [platform]: "Pick an IST date first." }));
      return;
    }

    const seq = (contestLookupSeqRef.current[platform] || 0) + 1;
    contestLookupSeqRef.current[platform] = seq;

    setSearchingByPlatform((prev) => ({ ...prev, [platform]: true }));
    setContestLookupErrorByPlatform((prev) => {
      const next = { ...prev };
      delete next[platform];
      return next;
    });

    lookupContests(platform, queryDate)
      .then((list) => {
        if (contestLookupSeqRef.current[platform] !== seq) return;
        const contests = Array.isArray(list) ? list : [];
        setFoundContestsByPlatform((prev) => ({ ...prev, [platform]: contests }));
        setHasSearchedByPlatform((prev) => ({ ...prev, [platform]: true }));
        if (contests.length === 1) {
          addContestWithLimits(platform, buildContestSelection(platform, contests[0], queryDate));
        }
        setSearchingByPlatform((prev) => ({ ...prev, [platform]: false }));
      })
      .catch((err) => {
        if (contestLookupSeqRef.current[platform] !== seq) return;
        setFoundContestsByPlatform((prev) => ({ ...prev, [platform]: [] }));
        setHasSearchedByPlatform((prev) => ({ ...prev, [platform]: true }));
        setContestLookupErrorByPlatform((prev) => ({
          ...prev,
          [platform]: err?.message || `Failed to load ${platform} contests.`,
        }));
        setSearchingByPlatform((prev) => ({ ...prev, [platform]: false }));
      });
  }

  function pollContestTask(platform, taskId) {
    stopContestTimer(platform);
    const gen = runGenerationRef.current;
    const tick = async () => {
      if (runGenerationRef.current !== gen) return;
      try {
        const snapshot = await fetchJson(`/api/progress/${encodeURIComponent(taskId)}`);
        if (runGenerationRef.current !== gen) return;
        setContestTasks((prev) => ({ ...prev, [platform]: snapshot }));
        if (snapshot.status === "COMPLETED") {
          setContestRunningByPlatform((prev) => ({ ...prev, [platform]: false }));
          return;
        }
        if (snapshot.status === "FAILED") {
          setContestRunningByPlatform((prev) => ({ ...prev, [platform]: false }));
          setContestError(snapshot.errorMessage || `${platform} task failed.`);
          return;
        }
        contestTimersRef.current[platform] = setTimeout(tick, 650);
      } catch (err) {
        if (runGenerationRef.current !== gen) return;
        if (err?.status === 410 || err?.status === 404) {
          handleSessionExpired();
          return;
        }
        setContestRunningByPlatform((prev) => ({ ...prev, [platform]: false }));
        setContestError(err.message);
      }
    };
    tick();
  }

  async function launchContestTask(platform, url, payload) {
    stopContestTimer(platform);
    setContestRunningByPlatform((prev) => ({ ...prev, [platform]: true }));
    try {
      const started = await postJson(url, payload);
      setContestTasks((prev) => ({ ...prev, [platform]: started }));
      pollContestTask(platform, started.taskId);
    } catch (err) {
      setContestRunningByPlatform((prev) => ({ ...prev, [platform]: false }));
      setContestError(err.message);
    }
  }

  async function startContestFetch() {
    setContestError("");
    setDownloadNotice("");
    setDuplicatePrompt(null);
    if (!activeJobId) {
      setContestError("Temp file deleted or missing. Upload your .xlsx file first.");
      return;
    }

    const missing = activeParsedPlatforms.find((p) => (selectedContestsByPlatform[p]?.length || 0) === 0);
    if (missing) {
      setContestError(`Select a ${missing} contest first.`);
      return;
    }

    const flatContests = activeParsedPlatforms.flatMap((p) => selectedContestsByPlatform[p] || []);
    if (flatContests.length === 0) {
      setContestError("Find and select at least one contest first.");
      return;
    }
    if (flatContests.length > MAX_TOTAL_CONTESTS) {
      setContestError(`Maximum ${MAX_TOTAL_CONTESTS} contests allowed in total.`);
      return;
    }

    activeParsedPlatforms.forEach((p) => stopContestTimer(p));
    setContestRunningByPlatform(
      activeParsedPlatforms.reduce((acc, p) => {
        acc[p] = true;
        return acc;
      }, {})
    );

    try {
      const data = await postJson(`/api/jobs/${encodeURIComponent(activeJobId)}/contests`, {
        contests: flatContests,
      });
      const startedTasks = data?.tasks || {};
      setContestTasks(startedTasks);
      setActiveRunType("contest");
      setResultsMode("contest");
      setLastRunSigByMode((prev) => ({ ...prev, contest: currentRunSigByMode.contest }));
      setActiveStep("preview-progress");
      Object.entries(startedTasks).forEach(([platform, task]) => {
        pollContestTask(platform, task.taskId);
      });
      activeParsedPlatforms.forEach((p) => {
        if (!startedTasks[p]) {
          setContestRunningByPlatform((prev) => ({ ...prev, [p]: false }));
        }
      });
    } catch (err) {
      setContestRunningByPlatform({});
      setContestError(err.message);
    }
  }

  function handleRetryContestPlatform(platform) {
    const task = contestTasks[platform];
    if (!activeJobId || !task?.taskId) return;
    setContestError("");
    launchContestTask(
      platform,
      `/api/jobs/${encodeURIComponent(activeJobId)}/retry/${encodeURIComponent(task.taskId)}`,
      {}
    );
  }

  function handleRetryAllContestFailed() {
    if (!activeJobId) return;
    setContestError("");
    activeParsedPlatforms.forEach((platform) => {
      const t = contestTasks[platform];
      if (t?.taskId && getRetryableCount(t) > 0 && !contestRunningByPlatform[platform]) {
        launchContestTask(
          platform,
          `/api/jobs/${encodeURIComponent(activeJobId)}/retry/${encodeURIComponent(t.taskId)}`,
          {}
        );
      }
    });
  }

  async function executeDownloadContestPlatform(platform, duplicateAction = "ask") {
    const task = contestTasks[platform];
    if (!selectedFile || !task) {
      setContestError("Please re-upload your .xlsx file to download.");
      return;
    }
    setContestError("");
    setDownloadNotice("");
    setContestDownloadingByPlatform((prev) => ({ ...prev, [platform]: true }));
    try {
      const result = await statelessDownloadBlob(
        selectedFile,
        [{ platform, task }],
        {
          onDuplicate: duplicateAction,
          filename: preview?.filename || selectedFile.name,
          fallbackName: `cp_tracker_${platform.toLowerCase()}.xlsx`,
        }
      );
      if (result.conflict) {
        setDuplicatePrompt({ target: platform, duplicates: result.duplicates });
        return;
      }
      if (task.taskId) {
        setDownloadedTaskIds((prev) => ({ ...prev, [task.taskId]: true }));
      }
      if (result.skippedContests.length > 0) {
        setDownloadNotice(`Skipped existing column(s): ${result.skippedContests.join(", ")}`);
      }
    } catch (err) {
      setContestError(err.message);
    } finally {
      setContestDownloadingByPlatform((prev) => ({ ...prev, [platform]: false }));
    }
  }

  async function executeDownloadAllPlatforms(duplicateAction = "ask") {
    if (!selectedFile) {
      setContestError("Please re-upload your .xlsx file to download.");
      return;
    }
    const pairs = activeParsedPlatforms
      .map((p) => (contestTasks[p]?.status === "COMPLETED" ? { platform: p, task: contestTasks[p] } : null))
      .filter(Boolean);
    if (pairs.length === 0) return;

    setContestError("");
    setDownloadNotice("");
    setAllDownloading(true);
    try {
      const result = await statelessDownloadBlob(selectedFile, pairs, {
        onDuplicate: duplicateAction,
        filename: preview?.filename || selectedFile.name,
        fallbackName: "cp_tracker_updated.xlsx",
      });
      if (result.conflict) {
        setDuplicatePrompt({ target: "ALL", duplicates: result.duplicates });
        return;
      }
      setDownloadedTaskIds((prev) => {
        const next = { ...prev };
        pairs.forEach(({ task }) => {
          if (task?.taskId) next[task.taskId] = true;
        });
        return next;
      });
      if (result.skippedContests.length > 0) {
        setDownloadNotice(`Skipped existing column(s): ${result.skippedContests.join(", ")}`);
      }
    } catch (err) {
      setContestError(err.message);
    } finally {
      setAllDownloading(false);
    }
  }

  async function handleDownloadContestPlatform(platform) {
    setDuplicatePrompt(null);
    await executeDownloadContestPlatform(platform, "ask");
  }

  async function handleDownloadAllContestPlatforms() {
    setDuplicatePrompt(null);
    await executeDownloadAllPlatforms("ask");
  }

  async function handleConfirmDuplicateDownload(duplicateAction) {
    const pending = duplicatePrompt;
    setDuplicatePrompt(null);
    if (!pending) return;
    if (pending.target === "ALL") {
      await executeDownloadAllPlatforms(duplicateAction);
    } else {
      await executeDownloadContestPlatform(pending.target, duplicateAction);
    }
  }

  // ---- Simple Codeforces Date / Range Polling ----
  function pollSimpleTask(taskId, setTask, setRunning, setErr, timerRef) {
    if (timerRef.current) clearTimeout(timerRef.current);
    const gen = runGenerationRef.current;
    const tick = async () => {
      if (runGenerationRef.current !== gen) return;
      try {
        const snapshot = await fetchJson(`/api/progress/${encodeURIComponent(taskId)}`);
        if (runGenerationRef.current !== gen) return;
        setTask(snapshot);
        if (snapshot.status === "COMPLETED") {
          setRunning(false);
          return;
        }
        if (snapshot.status === "FAILED") {
          setRunning(false);
          setErr(snapshot.errorMessage || "Task failed.");
          return;
        }
        timerRef.current = setTimeout(tick, 650);
      } catch (err) {
        if (runGenerationRef.current !== gen) return;
        if (err?.status === 410 || err?.status === 404) {
          handleSessionExpired();
          return;
        }
        setRunning(false);
        setErr(err.message);
      }
    };
    tick();
  }

  async function startSimpleTask(url, payload, setTask, setRunning, setErr, timerRef, runType) {
    setErr("");
    if (!activeJobId) {
      setErr("Upload session expired or deleted. Please upload your .xlsx file again.");
      return;
    }
    if (timerRef.current) clearTimeout(timerRef.current);
    setRunning(true);
    try {
      const started = await postJson(url, payload);
      setTask(started);
      if (runType) {
        setActiveRunType(runType);
        setResultsMode(runType);
        setLastRunSigByMode((prev) => ({ ...prev, [runType]: currentRunSigByMode[runType] }));
        setActiveStep("preview-progress");
      }
      pollSimpleTask(started.taskId, setTask, setRunning, setErr, timerRef);
    } catch (err) {
      setRunning(false);
      setErr(err.message);
    }
  }

  function startDateFetch() {
    if (!singleDate) {
      setDateError("Please pick an IST date.");
      return;
    }
    startSimpleTask(
      `/api/jobs/${encodeURIComponent(activeJobId)}/codeforces/date-range`,
      { startDate: singleDate, endDate: singleDate },
      setDateTask,
      setDateRunning,
      setDateError,
      dateTimerRef,
      "particular-date"
    );
  }

  function handleRetryDate() {
    if (!dateTask?.taskId || !activeJobId) return;
    startSimpleTask(
      `/api/jobs/${encodeURIComponent(activeJobId)}/retry/${encodeURIComponent(dateTask.taskId)}`,
      {},
      setDateTask,
      setDateRunning,
      setDateError,
      dateTimerRef,
      null
    );
  }

  async function handleDownloadDate() {
    if (!selectedFile || !dateTask) {
      setDateError("Please re-upload your .xlsx file to download.");
      return;
    }
    setDateError("");
    setDateDownloading(true);
    try {
      const result = await statelessDownloadBlob(
        selectedFile,
        [{ platform: dateTask.platform || "Codeforces", task: dateTask }],
        {
          onDuplicate: "skip",
          filename: preview?.filename || selectedFile.name,
          fallbackName: "cp_tracker_date.xlsx",
        }
      );
      if (!result.conflict && dateTask.taskId) {
        setDownloadedTaskIds((prev) => ({ ...prev, [dateTask.taskId]: true }));
      }
    } catch (err) {
      setDateError(err.message);
    } finally {
      setDateDownloading(false);
    }
  }

  function startRangeFetch() {
    if (!rangeStart || !rangeEnd) {
      setRangeError("Please pick both From and To IST dates.");
      return;
    }
    if (rangeEnd < rangeStart) {
      setRangeError("To Date cannot be earlier than From Date.");
      return;
    }
    startSimpleTask(
      `/api/jobs/${encodeURIComponent(activeJobId)}/codeforces/date-range`,
      { startDate: rangeStart, endDate: rangeEnd },
      setRangeTask,
      setRangeRunning,
      setRangeError,
      rangeTimerRef,
      "date-range"
    );
  }

  function handleRetryRange() {
    if (!rangeTask?.taskId || !activeJobId) return;
    startSimpleTask(
      `/api/jobs/${encodeURIComponent(activeJobId)}/retry/${encodeURIComponent(rangeTask.taskId)}`,
      {},
      setRangeTask,
      setRangeRunning,
      setRangeError,
      rangeTimerRef,
      null
    );
  }

  async function handleDownloadRange() {
    if (!selectedFile || !rangeTask) {
      setRangeError("Please re-upload your .xlsx file to download.");
      return;
    }
    setRangeError("");
    setRangeDownloading(true);
    try {
      const result = await statelessDownloadBlob(
        selectedFile,
        [{ platform: rangeTask.platform || "Codeforces", task: rangeTask }],
        {
          onDuplicate: "skip",
          filename: preview?.filename || selectedFile.name,
          fallbackName: "cp_tracker_range.xlsx",
        }
      );
      if (!result.conflict && rangeTask.taskId) {
        setDownloadedTaskIds((prev) => ({ ...prev, [rangeTask.taskId]: true }));
      }
    } catch (err) {
      setRangeError(err.message);
    } finally {
      setRangeDownloading(false);
    }
  }

  // ---- Ranking Handlers ----
  function metricToRankingTab(metric) {
    return metric === "RATING" ? "rating" : "solved";
  }

  function pollRankingTask(taskId, tabKey) {
    if (rankingTimerRef.current) clearTimeout(rankingTimerRef.current);
    const gen = runGenerationRef.current;
    const tick = async () => {
      if (runGenerationRef.current !== gen) return;
      try {
        const snapshot = await fetchJson(`/api/ranking/progress/${encodeURIComponent(taskId)}`);
        if (runGenerationRef.current !== gen) return;
        const resolvedTab = tabKey || metricToRankingTab(snapshot.metric);
        setRankingTask(snapshot);
        setRankingTasksByTab((prev) => ({ ...prev, [resolvedTab]: snapshot }));
        if (snapshot.status === "COMPLETED") {
          setRankingRunning(false);
          return;
        }
        if (snapshot.status === "FAILED") {
          setRankingRunning(false);
          setRankingError(snapshot.errorMessage || "Ranking task failed.");
          return;
        }
        rankingTimerRef.current = setTimeout(tick, 650);
      } catch (err) {
        if (runGenerationRef.current !== gen) return;
        if (err?.status === 410 || err?.status === 404) {
          handleSessionExpired();
          return;
        }
        setRankingRunning(false);
        setRankingError(err.message);
      }
    };
    tick();
  }

  async function startRankingFetch(navigateToProgress = true, overrideMetric = null) {
    setRankingError("");
    if (!activeJobId) {
      setRankingError("Upload session expired or deleted. Please upload your .xlsx file again.");
      return;
    }
    const targetPlatforms = rankingPlatforms.filter((p) => parsedPlatforms.includes(p));
    if (targetPlatforms.length === 0) {
      setRankingError("Select at least one parsed platform to rank.");
      return;
    }
    const metricToRun = overrideMetric || rankingMetric;
    if (metricToRun === "SOLVED_DATE_RANGE") {
      if (targetPlatforms.length !== 1 || targetPlatforms[0] !== "Codeforces") {
        setRankingError("Date range solved ranking is supported for Codeforces only.");
        return;
      }
      if (!rankingStartDate || !rankingEndDate) {
        setRankingError("Please pick both From and To IST dates.");
        return;
      }
      if (rankingEndDate < rankingStartDate) {
        setRankingError("To Date cannot be earlier than From Date.");
        return;
      }
    }

    const tabKey = metricToRankingTab(metricToRun);
    if (rankingTimerRef.current) clearTimeout(rankingTimerRef.current);
    setRankingRunning(true);
    setActiveRankingTab(tabKey);
    try {
      const started = await postJson(`/api/jobs/${encodeURIComponent(activeJobId)}/ranking`, {
        platforms: targetPlatforms,
        metric: metricToRun,
        startDate: rankingStartDate,
        endDate: rankingEndDate,
      });
      setRankingTask(started);
      setRankingTasksByTab((prev) => ({ ...prev, [tabKey]: started }));
      if (overrideMetric) {
        setRankingMetric(overrideMetric);
      }
      const nextSig = JSON.stringify([
        targetPlatforms,
        metricToRun,
        metricToRun === "SOLVED_DATE_RANGE" ? rankingStartDate : "",
        metricToRun === "SOLVED_DATE_RANGE" ? rankingEndDate : "",
      ]);
      if (navigateToProgress) {
        setActiveRunType("ranking");
        setResultsMode("ranking");
        setLastRunSigByMode((prev) => ({ ...prev, ranking: nextSig }));
        setActiveStep("preview-progress");
      } else {
        setResultsMode("ranking");
        setLastRunSigByMode((prev) => ({ ...prev, ranking: nextSig }));
      }
      pollRankingTask(started.taskId, tabKey);
    } catch (err) {
      setRankingRunning(false);
      setRankingError(err.message);
    }
  }

  async function handleRetryRanking(targetTab = null, goToProgress = false) {
    const tabKey = targetTab || activeRankingTab;
    const taskToRetry = (targetTab ? rankingTasksByTab[targetTab] : null) || rankingTask;
    if (!activeJobId || !taskToRetry?.taskId) return;
    setRankingError("");
    if (rankingTimerRef.current) clearTimeout(rankingTimerRef.current);
    setRankingRunning(true);
    if (goToProgress) {
      setSelectedFeature("ranking");
      setActiveRunType("ranking");
      setResultsMode("ranking");
      setActiveRankingTab(tabKey);
      setActiveStep("preview-progress");
    }
    try {
      const started = await postJson(
        `/api/jobs/${encodeURIComponent(activeJobId)}/ranking/retry/${encodeURIComponent(taskToRetry.taskId)}`,
        {}
      );
      setRankingTask(started);
      setRankingTasksByTab((prev) => ({ ...prev, [tabKey]: started }));
      pollRankingTask(started.taskId, tabKey);
    } catch (err) {
      setRankingRunning(false);
      setRankingError(err.message);
    }
  }

  async function handleDownloadRanking(targetTab = null) {
    const taskToDownload = (targetTab ? rankingTasksByTab[targetTab] : null) || rankingTask;
    if (!activeJobId || !taskToDownload?.taskId) {
      setRankingError("Upload session expired or already deleted.");
      return;
    }
    setRankingError("");
    setRankingDownloading(true);
    try {
      const url = `/api/jobs/${encodeURIComponent(activeJobId)}/ranking/download/${encodeURIComponent(taskToDownload.taskId)}?filename=${encodeURIComponent(preview?.filename || "")}`;
      await downloadBlob(url, "cp_tracker_ranking.xlsx");
      setDownloadedTaskIds((prev) => ({ ...prev, [taskToDownload.taskId]: true }));
      handleTempDeleted();
    } catch (err) {
      setRankingError(err.message);
    } finally {
      setRankingDownloading(false);
    }
  }

  function handleStartFromPreview() {
    if (selectedFeature === "contest") startContestFetch();
    else if (selectedFeature === "particular-date") startDateFetch();
    else if (selectedFeature === "date-range") startRangeFetch();
    else startRankingFetch(true);
  }

  const currentRunSigByMode = useMemo(
    () => ({
      contest: JSON.stringify(
        activeParsedPlatforms.map((p) => [
          p,
          (selectedContestsByPlatform[p] || []).map((c) => getContestSelectionKey(c)),
        ])
      ),
      "particular-date": JSON.stringify([singleDate]),
      "date-range": JSON.stringify([rangeStart, rangeEnd]),
      ranking: JSON.stringify([
        rankingPlatforms.filter((p) => parsedPlatforms.includes(p)),
        rankingMetric,
        rankingMetric === "SOLVED_DATE_RANGE" ? rankingStartDate : "",
        rankingMetric === "SOLVED_DATE_RANGE" ? rankingEndDate : "",
      ]),
    }),
    [
      activeParsedPlatforms,
      selectedContestsByPlatform,
      singleDate,
      rangeStart,
      rangeEnd,
      rankingPlatforms,
      parsedPlatforms,
      rankingMetric,
      rankingStartDate,
      rankingEndDate,
    ]
  );

  const hasStartedCurrentMode = useMemo(() => {
    const matchesSig = Boolean(
      lastRunSigByMode[selectedFeature] && lastRunSigByMode[selectedFeature] === currentRunSigByMode[selectedFeature]
    );
    if (selectedFeature === "contest") {
      return (
        Object.values(contestRunningByPlatform).some(Boolean) ||
        (matchesSig && activeParsedPlatforms.some((p) => Boolean(contestTasks[p])))
      );
    }
    if (selectedFeature === "particular-date") {
      return dateRunning || (matchesSig && Boolean(dateTask));
    }
    if (selectedFeature === "date-range") {
      return rangeRunning || (matchesSig && Boolean(rangeTask));
    }
    return rankingRunning || (matchesSig && Boolean(rankingTask));
  }, [
    selectedFeature,
    lastRunSigByMode,
    currentRunSigByMode,
    contestRunningByPlatform,
    activeParsedPlatforms,
    contestTasks,
    dateRunning,
    dateTask,
    rangeRunning,
    rangeTask,
    rankingRunning,
    rankingTask,
  ]);

  const previewStarting =
    selectedFeature === "contest"
      ? Object.values(contestRunningByPlatform).some(Boolean)
      : selectedFeature === "particular-date"
        ? dateRunning
        : selectedFeature === "date-range"
          ? rangeRunning
          : rankingRunning;

  const canStartPreview =
    Boolean(activeJobId) &&
    !previewStarting &&
    (selectedFeature === "contest"
      ? activeParsedPlatforms.length > 0 &&
        activeParsedPlatforms.every((p) => (selectedContestsByPlatform[p]?.length || 0) > 0)
      : selectedFeature === "particular-date"
        ? Boolean(singleDate) && activeParsedPlatforms.includes("Codeforces")
        : selectedFeature === "date-range"
          ? Boolean(rangeStart && rangeEnd && rangeEnd >= rangeStart) && activeParsedPlatforms.includes("Codeforces")
          : rankingPlatforms.filter((p) => parsedPlatforms.includes(p)).length > 0);

  const resultsError =
    resultsMode === "contest"
      ? contestError
      : resultsMode === "particular-date"
        ? dateError
        : resultsMode === "date-range"
          ? rangeError
          : rankingError;

  function handleNavigate(step) {
    setActiveStep(step);
    window.scrollTo(0, 0);
  }

  return (
    <MotionConfig reducedMotion="user">
      <div className="min-h-screen w-full overflow-x-clip bg-canvas text-ink flex flex-col">
        <WorkflowHeader
          activeStep={activeStep}
          onSelectStep={handleNavigate}
          enabledSteps={enabledSteps}
          runningSteps={runningSteps}
          theme={theme}
          onToggleTheme={toggleTheme}
        />

        <main
          className={
            activeStep === "home" || activeStep === "services"
              ? "w-full flex-1"
              : "mx-auto w-full max-w-7xl flex-1 px-4 py-6 md:px-6 md:py-7"
          }
        >
          {sessionExpiredMessage ? (
            <div
              role="alert"
              className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-300 bg-amber-50 px-4 py-3 text-sm text-amber-950 dark:border-amber-700/60 dark:bg-amber-950/40 dark:text-amber-100"
            >
              <span>{sessionExpiredMessage}</span>
              <button
                type="button"
                onClick={() => {
                  setSessionExpiredMessage("");
                  setActiveStep("upload");
                }}
                className="rounded-lg bg-amber-900 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-800 dark:bg-amber-500 dark:text-amber-950 dark:hover:bg-amber-400"
              >
                Upload again
              </button>
            </div>
          ) : null}
          {storageWarning ? (
            <div
              role="status"
              className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-300 bg-amber-50 px-4 py-3 text-sm text-amber-950 dark:border-amber-700/60 dark:bg-amber-950/40 dark:text-amber-100"
            >
              <span>{storageWarning}</span>
              <button
                type="button"
                onClick={() => setStorageWarning("")}
                className="rounded-lg border border-amber-400 px-2.5 py-1 text-xs font-medium hover:bg-amber-100 dark:hover:bg-amber-900/40"
              >
                Dismiss
              </button>
            </div>
          ) : null}
          {activeStep === "home" ? <HomeView onNavigate={handleNavigate} /> : null}
          {activeStep === "services" ? <ServicesView onNavigate={handleNavigate} /> : null}
          {activeStep === "upload" ? (
            <UploadSetupView
              selectedPlatforms={selectedPlatforms}
              onTogglePlatform={togglePlatform}
              selectedFeature={selectedFeature}
              onSelectFeature={setSelectedFeature}
              selectedFile={selectedFile}
              onSelectFile={handleSelectFile}
              onClearFile={handleRemoveFile}
              uploading={uploading}
              uploadProgress={uploadProgress}
              reparsing={reparsing}
              uploadError={uploadError}
              onDismissUploadError={() => setUploadError("")}
              onRetryUpload={() =>
                performUpload(selectedFile, selectedPlatforms, Boolean(preview && activeJobId), false)
              }
              preview={preview}
              activeJobId={activeJobId}
              unparsedSelected={unparsedSelected}
              onReparse={handleReparse}
              onContinue={handleContinueFromUpload}
              contestDateByPlatform={contestDateByPlatform}
              onChangeContestDate={handleContestDateChangeForPlatform}
              searchingByPlatform={searchingByPlatform}
              foundContestsByPlatform={foundContestsByPlatform}
              hasSearchedByPlatform={hasSearchedByPlatform}
              selectedContestsByPlatform={selectedContestsByPlatform}
              contestLookupErrorByPlatform={contestLookupErrorByPlatform}
              contestLimitError={contestLimitError}
              contestError={contestError}
              expandedPlatform={expandedPlatform}
              onToggleExpandPlatform={handleToggleExpandPlatform}
              onFindContestsForPlatform={handleFindContestsForPlatform}
              onToggleContestSelection={handleToggleContestSelection}
              onRemoveSelectedContest={handleRemoveSelectedContest}
              singleDate={singleDate}
              setSingleDate={setSingleDate}
              rangeStart={rangeStart}
              setRangeStart={setRangeStart}
              rangeEnd={rangeEnd}
              setRangeEnd={setRangeEnd}
              rankingMetric={rankingMetric}
              setRankingMetric={setRankingMetric}
              rankingStartDate={rankingStartDate}
              setRankingStartDate={setRankingStartDate}
              rankingEndDate={rankingEndDate}
              setRankingEndDate={setRankingEndDate}
              onSelectCodeforcesOnly={handleSelectCodeforcesOnly}
            />
          ) : null}

          {activeStep === "preview-progress" && preview ? (
            <PreviewProgressView
              preview={preview}
              activeJobId={activeJobId}
              selectedFeature={selectedFeature}
              activePlatforms={activeParsedPlatforms}
              selectedContestsByPlatform={selectedContestsByPlatform}
              contestTasks={contestTasks}
              contestRunningByPlatform={contestRunningByPlatform}
              contestError={contestError}
              singleDate={singleDate}
              dateTask={dateTask}
              dateRunning={dateRunning}
              dateError={dateError}
              rangeStart={rangeStart}
              rangeEnd={rangeEnd}
              rangeTask={rangeTask}
              rangeRunning={rangeRunning}
              rangeError={rangeError}
              rankingPlatforms={rankingPlatforms}
              rankingMetric={rankingMetric}
              rankingStartDate={rankingStartDate}
              rankingEndDate={rankingEndDate}
              rankingTask={rankingTask}
              rankingRunning={rankingRunning}
              rankingError={rankingError}
              hasStartedCurrentMode={hasStartedCurrentMode}
              canStart={canStartPreview}
              starting={previewStarting}
              onStartFetch={handleStartFromPreview}
              onRetryContestPlatform={handleRetryContestPlatform}
              onRetryAllContestFailed={handleRetryAllContestFailed}
              onRetryDate={handleRetryDate}
              onRetryRange={handleRetryRange}
              onRetryRanking={() => handleRetryRanking(null, false)}
              onBackToSetup={handleBackToSetup}
              onGoToResults={() => {
                setResultsMode(selectedFeature);
                setActiveStep("results");
              }}
              onClearSession={handleClearSession}
            />
          ) : null}

          {activeStep === "results" ? (
            <ResultsOverviewView
              resultsMode={resultsMode}
              preview={preview}
              activeJobId={activeJobId}
              onClearSession={handleClearSession}
              activePlatforms={activeParsedPlatforms}
              contestTasks={contestTasks}
              contestRunningByPlatform={contestRunningByPlatform}
              contestDownloadingByPlatform={contestDownloadingByPlatform}
              allDownloading={allDownloading}
              checkingDuplicates={checkingDuplicates}
              duplicatePrompt={duplicatePrompt}
              downloadNotice={downloadNotice}
              dateTask={dateTask}
              dateRunning={dateRunning}
              dateDownloading={dateDownloading}
              rangeTask={rangeTask}
              rangeRunning={rangeRunning}
              rangeDownloading={rangeDownloading}
              rankingPlatforms={rankingPlatforms.filter((p) => parsedPlatforms.includes(p))}
              rankingMetric={rankingMetric}
              setRankingMetric={setRankingMetric}
              rankingStartDate={rankingStartDate}
              setRankingStartDate={setRankingStartDate}
              rankingEndDate={rankingEndDate}
              setRankingEndDate={setRankingEndDate}
              rankingTasksByTab={rankingTasksByTab}
              activeRankingTab={activeRankingTab}
              onSelectRankingTab={setActiveRankingTab}
              rankingRunning={rankingRunning}
              rankingDownloading={rankingDownloading}
              onFetchRankingTab={(_tabId, metricToRun) => startRankingFetch(false, metricToRun)}
              onRetryRankingAndGoToProgress={(tabId) => handleRetryRanking(tabId, true)}
              onDownloadRanking={handleDownloadRanking}
              downloadedTaskIds={downloadedTaskIds}
              error={resultsError}
              onRetryContestPlatform={handleRetryContestPlatform}
              onRetryDate={handleRetryDate}
              onRetryRange={handleRetryRange}
              onDownloadContestPlatform={handleDownloadContestPlatform}
              onDownloadAllContestPlatforms={handleDownloadAllContestPlatforms}
              onConfirmDuplicateDownload={handleConfirmDuplicateDownload}
              onCancelDuplicatePrompt={() => setDuplicatePrompt(null)}
              onDownloadDate={handleDownloadDate}
              onDownloadRange={handleDownloadRange}
              onBackToProgress={() => {
                setSelectedFeature(resultsMode);
                setActiveStep("preview-progress");
              }}
            />
          ) : null}
        </main>
      </div>
    </MotionConfig>
  );
}
