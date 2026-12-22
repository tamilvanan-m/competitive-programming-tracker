package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.UnifiedStudent;
import com.cptracker.service.client.CodeChefClient;
import com.cptracker.service.client.CodeforcesClient;
import com.cptracker.service.client.LeetCodeClient;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * Queues platform fetch jobs in per-platform single-worker executors so long runs respect rate limits and never time out.
 */
@Service
public class PlatformQueueService {

    public static final int MAX_CONTESTS_PER_PLATFORM = 10;
    public static final int MAX_TOTAL_CONTESTS = 20;

    private final CodeforcesClient codeforcesClient;
    private final LeetCodeClient leetCodeClient;
    private final CodeChefClient codeChefClient;
    private final JobStorageService jobStorageService;
    private final TrackerProperties properties;
    private final PlatformPool codeforcesPool;
    private final PlatformPool leetcodePool;
    private final PlatformPool codechefPool;
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

    private record QueuedEntry(String taskId, Runnable work, CompletableFuture<Void> future) {
    }

    /**
     * Bounded per-platform worker pool with strict FIFO queue and live 1-based queuePosition.
     * Releases its slot in finally on completion, failure, or cancel.
     */
    private static final class PlatformPool {
        private final ExecutorService executor;
        private final int maxActive;
        private int activeCount = 0;
        private final Deque<QueuedEntry> waiting = new ArrayDeque<>();

        PlatformPool(int maxActive) {
            this.maxActive = Math.max(1, maxActive);
            this.executor = Executors.newFixedThreadPool(this.maxActive);
        }

        synchronized Future<?> submit(String taskId, Runnable work) {
            CompletableFuture<Void> handle = new CompletableFuture<>();
            if (activeCount < maxActive) {
                activeCount++;
                runOnExecutor(handle, work);
            } else {
                waiting.addLast(new QueuedEntry(taskId, work, handle));
            }
            return handle;
        }

        private void runOnExecutor(CompletableFuture<Void> handle, Runnable work) {
            try {
                executor.submit(() -> {
                    if (handle.isCancelled()) {
                        onSlotReleased();
                        return;
                    }
                    try {
                        work.run();
                        handle.complete(null);
                    } catch (Throwable t) {
                        handle.completeExceptionally(t);
                    } finally {
                        onSlotReleased();
                    }
                });
            } catch (Throwable t) {
                handle.completeExceptionally(t);
                onSlotReleased();
            }
        }

        private synchronized void onSlotReleased() {
            activeCount = Math.max(0, activeCount - 1);
            while (activeCount < maxActive && !waiting.isEmpty()) {
                QueuedEntry next = waiting.removeFirst();
                if (next.future().isCancelled()) {
                    continue;
                }
                activeCount++;
                runOnExecutor(next.future(), next.work());
            }
        }

        synchronized void cancelWaiting(String taskId) {
            waiting.removeIf(entry -> {
                if (entry.taskId().equals(taskId)) {
                    entry.future().cancel(true);
                    return true;
                }
                return false;
            });
        }

        synchronized int queuePositionOf(String taskId) {
            int pos = 1;
            for (QueuedEntry entry : waiting) {
                if (entry.taskId().equals(taskId)) {
                    return pos;
                }
                pos++;
            }
            return 0;
        }

        void shutdown() {
            executor.shutdownNow();
        }
    }

    private PlatformPool poolFor(String platform) {
        if ("Codeforces".equals(platform)) {
            return codeforcesPool;
        } else if ("LeetCode".equals(platform)) {
            return leetcodePool;
        }
        return codechefPool;
    }

    private void ensureNoActiveJobForUserAndPlatform(String jobId, String platform) {
        for (TaskState state : tasks.values()) {
            if (state.jobId.equals(jobId)
                    && state.platform.equalsIgnoreCase(platform)
                    && !state.isTerminal()) {
                throw new IllegalStateException(
                        "A " + platform + " fetch is already running for this upload. Please wait or cancel it first."
                );
            }
        }
    }

    /**
     * Returns true when any platform fetch task is currently queued or running.
     */
    public boolean hasRunningTask() {
        for (TaskState state : tasks.values()) {
            String status = state.snapshot().status();
            if ("QUEUED".equals(status) || "RUNNING".equals(status) || "RETRYING".equals(status)) {
                return true;
            }
        }
        return false;
    }

    public PlatformQueueService(
            CodeforcesClient codeforcesClient,
            LeetCodeClient leetCodeClient,
            CodeChefClient codeChefClient,
            JobStorageService jobStorageService,
            TrackerProperties properties
    ) {
        this.codeforcesClient = codeforcesClient;
        this.leetCodeClient = leetCodeClient;
        this.codeChefClient = codeChefClient;
        this.jobStorageService = jobStorageService;
        this.properties = properties;
        int maxActive = Math.max(1, properties.getMaxActiveJobs());
        this.codeforcesPool = new PlatformPool(maxActive);
        this.leetcodePool = new PlatformPool(maxActive);
        this.codechefPool = new PlatformPool(maxActive);
    }

    /**
     * Enqueues a background single-contest Codeforces fetch (delegates to multi-contest as a list of one).
     */
    public FetchTaskStatus enqueueCodeforcesContest(
            String jobId,
            String contestDate,
            long contestId,
            String contestName,
            List<UnifiedStudent> students
    ) {
        ContestSelection single = new ContestSelection(
                "Codeforces", String.valueOf(contestId), contestName, contestDate, 0L, 0L, "", ""
        );
        return enqueueMultiContest(jobId, "Codeforces", List.of(single), students);
    }

    /**
     * Enqueues a background Codeforces Particular Date or Date Range fetch in IST.
     */
    public FetchTaskStatus enqueueCodeforcesDateRange(
            String jobId,
            LocalDate startDate,
            LocalDate endDate,
            List<UnifiedStudent> students
    ) {
        ensureNoActiveJobForUserAndPlatform(jobId, "Codeforces");
        String taskId = UUID.randomUUID().toString().replace("-", "");
        String featureType = startDate.equals(endDate) ? "DATE" : "RANGE";
        String label = startDate.equals(endDate)
                ? startDate + " Solved"
                : startDate + " to " + endDate + " Solved";
        TaskState state = new TaskState(
                taskId, jobId, "Codeforces", featureType, 0L, "", label, startDate.toString(), endDate.toString(),
                students, List.of(), students.size(), null
        );
        tasks.put(taskId, state);

        state.setFuture(codeforcesPool.submit(taskId, () -> runSingleModeStudentTask(state, students, null, student -> {
            String handle = student.getUsernames().getOrDefault("Codeforces", "");
            return codeforcesClient.fetchSolvedInIstRange(
                    startDate,
                    endDate,
                    student.getRegisterNumber(),
                    student.getDisplayName(),
                    handle
            );
        })));
        return state.snapshot();
    }

    /**
     * Enqueues a background single-contest LeetCode fetch (delegates to multi-contest as a list of one).
     */
    public FetchTaskStatus enqueueLeetCodeContest(
            String jobId,
            String contestDate,
            String titleSlug,
            String contestTitle,
            long contestStartTimeSeconds,
            List<UnifiedStudent> students
    ) {
        ContestSelection single = new ContestSelection(
                "LeetCode", titleSlug, contestTitle, contestDate, contestStartTimeSeconds, 0L, "", ""
        );
        return enqueueMultiContest(jobId, "LeetCode", List.of(single), students);
    }

    /**
     * Enqueues a background single-contest CodeChef fetch (delegates to multi-contest as a list of one).
     */
    public FetchTaskStatus enqueueCodeChefContest(
            String jobId,
            String contestDate,
            String contestCode,
            String contestName,
            List<UnifiedStudent> students
    ) {
        ContestSelection single = new ContestSelection(
                "CodeChef", contestCode, contestName, contestDate, 0L, 0L, "", ""
        );
        return enqueueMultiContest(jobId, "CodeChef", List.of(single), students);
    }

    /**
     * Enqueues one platform task that processes every student once across all selected contests (sorted by start time).
     */
    public FetchTaskStatus enqueueMultiContest(
            String jobId,
            String platform,
            List<ContestSelection> rawSelections,
            List<UnifiedStudent> students
    ) {
        List<ContestSelection> sorted = sortAndDeduplicateSelections(platform, rawSelections);
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("At least one " + platform + " contest must be selected.");
        }
        if (sorted.size() > MAX_CONTESTS_PER_PLATFORM) {
            throw new IllegalArgumentException(
                    "Too many contests for " + platform + " (max " + MAX_CONTESTS_PER_PLATFORM + " per platform)."
            );
        }

        ContestSelection first = sorted.get(0);
        long primaryContestId = "Codeforces".equals(platform)
                ? tryParseLong(first.contestCode())
                : first.startTimeSeconds();
        String label = sorted.size() == 1
                ? first.displayTitle()
                : sorted.size() + " contests";

        ensureNoActiveJobForUserAndPlatform(jobId, platform);
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskState state = new TaskState(
                taskId, jobId, platform, "CONTEST", primaryContestId, first.contestKey(),
                label, first.contestDate(), "", students, sorted, students.size(), null
        );
        tasks.put(taskId, state);

        Map<String, List<ContestSelection>> targetsByReg = new LinkedHashMap<>();
        for (UnifiedStudent s : students) {
            targetsByReg.put(s.getRegisterNumber(), sorted);
        }

        state.setFuture(poolFor(platform).submit(taskId, () -> runMultiContestTask(state, students, targetsByReg)));
        return snapshotWithQueuePos(state);
    }

    /**
     * Submits work to the bounded multi-user worker pool for the given platform.
     */
    public Future<?> submitPlatformTask(String platform, Runnable work) {
        return poolFor(platform).submit(UUID.randomUUID().toString(), work);
    }

    private FetchTaskStatus snapshotWithQueuePos(TaskState state) {
        FetchTaskStatus snap = state.snapshot();
        int qPos = ("QUEUED".equals(snap.status())) ? poolFor(state.platform).queuePositionOf(state.taskId) : 0;
        if (qPos == snap.queuePosition()) {
            return snap;
        }
        return new FetchTaskStatus(
                snap.taskId(), snap.jobId(), snap.platform(), snap.featureType(), snap.status(),
                snap.completed(), snap.blockedCount(), snap.retryableCount(), snap.total(),
                snap.currentStudent(), snap.contestId(), snap.contestName(), snap.contestDate(),
                snap.endDate(), snap.results(), snap.errorMessage(), snap.contests(),
                snap.contestsProcessed(), snap.contestsTotal(), snap.resultsByContest(),
                snap.etaSeconds(), qPos
        );
    }

    /**
     * Re-runs only retryable (BLOCKED / TEMP_ERROR) (student, contest) pairs, preserving all other cells untouched.
     */
    public FetchTaskStatus enqueueRetryFailed(String jobId, String previousTaskId) {
        TaskState prev = tasks.get(previousTaskId);
        if (prev == null || !jobId.equals(prev.jobId) || !"COMPLETED".equals(prev.status)) {
            return null;
        }

        Map<String, UnifiedStudent> studentsByReg = new LinkedHashMap<>();
        for (UnifiedStudent s : prev.students) {
            studentsByReg.put(s.getRegisterNumber(), s);
        }

        if ("CONTEST".equals(prev.featureType) && !prev.contests.isEmpty()) {
            Map<String, Map<String, ContestStudentResult>> baseByContest = prev.copyResultsByContestMap();
            Map<String, List<ContestSelection>> retryContestsByReg = new LinkedHashMap<>();

            for (ContestSelection contest : prev.contests) {
                Map<String, ContestStudentResult> rows = baseByContest.getOrDefault(contest.contestKey(), Map.of());
                for (Map.Entry<String, ContestStudentResult> entry : rows.entrySet()) {
                    ContestStudentResult res = entry.getValue();
                    if (res.statusType() != null && res.statusType().isRetryable()) {
                        retryContestsByReg
                                .computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                                .add(contest);
                    }
                }
            }

            List<UnifiedStudent> retryStudents = new ArrayList<>();
            for (String regNo : retryContestsByReg.keySet()) {
                UnifiedStudent matched = studentsByReg.get(regNo);
                if (matched != null) {
                    retryStudents.add(matched);
                }
            }

            if (retryStudents.isEmpty()) {
                throw new IllegalStateException("No retryable failures (blocked or temporary errors) to retry.");
            }

            String retryTaskId = UUID.randomUUID().toString().replace("-", "");
            TaskState retryState = new TaskState(
                    retryTaskId, jobId, prev.platform, prev.featureType, prev.contestId, prev.contestRef,
                    prev.contestName, prev.contestDate, prev.endDate, prev.students, prev.contests,
                    retryStudents.size(), baseByContest
            );
            tasks.put(retryTaskId, retryState);

            retryState.setFuture(submitPlatformTask(prev.platform, () -> runMultiContestTask(retryState, retryStudents, retryContestsByReg)));
            return retryState.snapshot();
        }

        // Single-mode DATE / RANGE retry path (unchanged)
        List<ContestStudentResult> previousResults = prev.copySingleResults();
        Map<String, ContestStudentResult> baseByReg = new LinkedHashMap<>();
        List<UnifiedStudent> retryStudents = new ArrayList<>();

        for (ContestStudentResult res : previousResults) {
            baseByReg.put(res.registerNumber(), res);
            if (res.statusType() != null && res.statusType().isRetryable()) {
                UnifiedStudent matched = studentsByReg.get(res.registerNumber());
                if (matched != null) {
                    retryStudents.add(matched);
                }
            }
        }

        if (retryStudents.isEmpty()) {
            throw new IllegalStateException("No retryable failures (blocked or temporary errors) to retry.");
        }

        String retryTaskId = UUID.randomUUID().toString().replace("-", "");
        TaskState retryState = new TaskState(
                retryTaskId, jobId, prev.platform, prev.featureType, prev.contestId, prev.contestRef,
                prev.contestName, prev.contestDate, prev.endDate, prev.students, List.of(),
                retryStudents.size(), null
        );
        tasks.put(retryTaskId, retryState);

        LocalDate start = LocalDate.parse(prev.contestDate);
        LocalDate end = prev.endDate != null && !prev.endDate.isBlank() ? LocalDate.parse(prev.endDate) : start;
        retryState.setFuture(codeforcesPool.submit(retryTaskId, () -> runSingleModeStudentTask(retryState, retryStudents, baseByReg, student ->
                codeforcesClient.fetchSolvedInIstRange(
                        start,
                        end,
                        student.getRegisterNumber(),
                        student.getDisplayName(),
                        student.getUsernames().getOrDefault("Codeforces", "")
                )
        )));
        return retryState.snapshot();
    }

    /**
     * Returns the current progress snapshot for a queued/running/completed task, or null if not found.
     * Records poll time for closed-tab detection and terminal delivery time for post-completion cleanup.
     */
    public FetchTaskStatus getProgress(String taskId) {
        TaskState state = tasks.get(taskId);
        if (state == null) {
            return null;
        }
        state.markPolled();
        FetchTaskStatus snapshot = snapshotWithQueuePos(state);
        if (state.isTerminal()) {
            state.markDeliveredIfNeeded();
        }
        return snapshot;
    }

    /**
     * Sweeps every 60 seconds:
     * - Cancels and removes active tasks with no browser poll for 10 minutes (closed tab).
     * - Removes completed/failed tasks 5 minutes after results were delivered to the browser.
     * - Removes any task older than 30 minutes regardless of state.
     */
    @Scheduled(fixedDelay = 60_000)
    public void cleanupStaleTasks() {
        Instant now = Instant.now();
        Instant idleCutoff = now.minus(10, ChronoUnit.MINUTES);
        Instant deliveredCutoff = now.minus(5, ChronoUnit.MINUTES);
        Instant absoluteCutoff = now.minus(30, ChronoUnit.MINUTES);
        tasks.entrySet().removeIf(entry -> {
            TaskState state = entry.getValue();
            if (!state.isTerminal() && state.lastPolledAt.isBefore(idleCutoff)) {
                state.cancel();
                jobStorageService.deleteJob(state.jobId);
                return true;
            }
            if (state.isTerminal() && state.completedDeliveredAt != null
                    && state.completedDeliveredAt.isBefore(deliveredCutoff)) {
                return true;
            }
            if (state.updatedAt.isBefore(absoluteCutoff)) {
                state.cancel();
                return true;
            }
            return false;
        });
    }

    /**
     * Removes any task results belonging to a deleted upload job.
     */
    public void removeTasksForJob(String jobId) {
        tasks.entrySet().removeIf(entry -> {
            TaskState state = entry.getValue();
            if (state.jobId.equals(jobId)) {
                poolFor(state.platform).cancelWaiting(state.taskId);
                state.cancel();
                return true;
            }
            return false;
        });
    }

    /**
     * Removes task snapshots for one platform inside a job (including pre-retry snapshots).
     */
    public void removeTasksForJobAndPlatform(String jobId, String platform) {
        tasks.entrySet().removeIf(entry ->
                entry.getValue().jobId.equals(jobId)
                        && entry.getValue().platform.equalsIgnoreCase(platform));
    }

    /**
     * Returns true when the job still has undownloaded tasks for any other platform.
     */
    public boolean hasOtherPlatformTasks(String jobId, String platform) {
        return tasks.values().stream().anyMatch(state ->
                state.jobId.equals(jobId) && !state.platform.equalsIgnoreCase(platform));
    }

    /**
     * Periodically cleans up old task snapshots beyond the configured TTL.
     */
    @Scheduled(fixedDelay = 300_000)
    public void cleanupExpiredTasks() {
        Instant cutoff = Instant.now().minus(properties.getJobTtlMinutes(), ChronoUnit.MINUTES);
        tasks.entrySet().removeIf(entry -> {
            TaskState state = entry.getValue();
            return state.isTerminal() && state.updatedAt.isBefore(cutoff);
        });
    }

    @PreDestroy
    public void shutdown() {
        codeforcesPool.shutdown();
        leetcodePool.shutdown();
        codechefPool.shutdown();
    }

    private void runMultiContestTask(
            TaskState state,
            List<UnifiedStudent> studentsToProcess,
            Map<String, List<ContestSelection>> targetsByReg
    ) {
        state.markRunning();
        try {
            Map<String, LeetCodeClient.ContestDetail> lcDetailsByKey = new HashMap<>();
            Map<String, Boolean> lcHistoryPublishedByKey = new HashMap<>();
            Map<String, List<LeetCodeClient.ContestCheckOutcome>> lcOutcomesByKey = new LinkedHashMap<>();
            CodeChefClient.RunSession ccSession = "CodeChef".equals(state.platform)
                    ? codeChefClient.newRunSession()
                    : null;
            if (ccSession != null) {
                state.setCodeChefSession(ccSession);
            }

            if ("LeetCode".equals(state.platform)) {
                for (ContestSelection c : state.contests) {
                    if (Thread.currentThread().isInterrupted()) {
                        state.markFailed("Task was interrupted.");
                        return;
                    }
                    LeetCodeClient.ContestDetail detail = leetCodeClient.fetchContestDetail(c.contestCode());
                    if (detail != null) {
                        lcDetailsByKey.put(c.contestKey(), detail);
                    }
                }
            }

            for (UnifiedStudent student : studentsToProcess) {
                if (state.cancelled || Thread.currentThread().isInterrupted()) {
                    state.markFailed("Task was cancelled.");
                    return;
                }
                if (jobStorageService.getJobDir(state.jobId) == null) {
                    state.markFailed("Upload session was cleared or expired.");
                    return;
                }

                jobStorageService.touchJob(state.jobId);
                String handle = student.getUsernames().getOrDefault(state.platform, "");
                state.setCurrentStudent(student.getDisplayName() + (handle.isEmpty() ? "" : " (" + handle + ")"));

                List<ContestSelection> studentTargets = targetsByReg.getOrDefault(student.getRegisterNumber(), state.contests);
                Map<String, ContestStudentResult> perContestResults;

                if ("Codeforces".equals(state.platform)) {
                    if (studentTargets.size() == 1) {
                        ContestSelection only = studentTargets.get(0);
                        long cid = tryParseLong(only.contestCode());
                        ContestStudentResult singleRes = codeforcesClient.fetchContestResult(
                                cid, student.getRegisterNumber(), student.getDisplayName(), handle
                        );
                        perContestResults = Map.of(only.contestKey(), singleRes);
                    } else {
                        perContestResults = codeforcesClient.fetchContestsForStudent(
                                studentTargets, student.getRegisterNumber(), student.getDisplayName(), handle
                        );
                    }
                } else if ("LeetCode".equals(state.platform)) {
                    Map<String, LeetCodeClient.ContestCheckOutcome> outcomes = leetCodeClient.fetchContestsForStudent(
                            lcDetailsByKey, studentTargets, student.getRegisterNumber(), student.getDisplayName(), handle
                    );
                    perContestResults = new LinkedHashMap<>();
                    for (Map.Entry<String, LeetCodeClient.ContestCheckOutcome> entry : outcomes.entrySet()) {
                        String key = entry.getKey();
                        LeetCodeClient.ContestCheckOutcome outcome = entry.getValue();
                        perContestResults.put(key, outcome.result());
                        if (outcome.historyPublishedForContest()) {
                            lcHistoryPublishedByKey.put(key, true);
                        }
                        lcOutcomesByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(outcome);
                    }
                } else {
                    if (ccSession != null && ccSession.isCircuitTripped()) {
                        perContestResults = new LinkedHashMap<>();
                        for (ContestSelection c : studentTargets) {
                            perContestResults.put(c.contestKey(), ContestStudentResult.error(
                                    student.getRegisterNumber(), student.getDisplayName(), handle,
                                    CellStatus.BLOCKED, "CodeChef paused — use Retry failed only",
                                    CodeChefClient.CIRCUIT_BREAKER_REASON
                            ));
                        }
                    } else {
                        perContestResults = codeChefClient.fetchContestsForStudent(
                                studentTargets, student.getRegisterNumber(), student.getDisplayName(), handle, ccSession
                        );
                        boolean anyBlocked = perContestResults.values().stream()
                                .anyMatch(r -> r.statusType() == CellStatus.BLOCKED || CodeChefClient.isBlockedReason(r.note()));
                        if (ccSession != null) {
                            ccSession.recordStudentOutcome(anyBlocked);
                        }
                    }
                }

                state.recordMultiContestResults(student.getRegisterNumber(), perContestResults);
            }

            if (ccSession != null) {
                ccSession.logSummary("contest", studentsToProcess.size());
            }

            // LeetCode post-pass: if history is published for a contest, upgrade fallback non-error rows to verified No/NA.
            if ("LeetCode".equals(state.platform)) {
                for (Map.Entry<String, Boolean> entry : lcHistoryPublishedByKey.entrySet()) {
                    if (!Boolean.TRUE.equals(entry.getValue())) {
                        continue;
                    }
                    String key = entry.getKey();
                    for (LeetCodeClient.ContestCheckOutcome outcome : lcOutcomesByKey.getOrDefault(key, List.of())) {
                        ContestStudentResult r = outcome.result();
                        if (outcome.usedFallback() && !"Error".equalsIgnoreCase(r.attended())) {
                            ContestStudentResult verifiedNo = new ContestStudentResult(
                                    r.registerNumber(), r.studentName(), r.handle(),
                                    "No", "NA", "Verified: did not attend contest"
                            );
                            state.putSingleContestCell(key, r.registerNumber(), verifiedNo);
                        }
                    }
                }
            }

            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching " + state.platform + " results.");
        }
    }

    private void runSingleModeStudentTask(
            TaskState state,
            List<UnifiedStudent> students,
            Map<String, ContestStudentResult> baseByReg,
            Function<UnifiedStudent, ContestStudentResult> fetcher
    ) {
        state.markRunning();
        try {
            for (UnifiedStudent student : students) {
                if (state.cancelled || Thread.currentThread().isInterrupted()) {
                    state.markFailed("Task was cancelled.");
                    return;
                }
                if (jobStorageService.getJobDir(state.jobId) == null) {
                    state.markFailed("Upload session was cleared or expired.");
                    return;
                }

                jobStorageService.touchJob(state.jobId);
                String handle = student.getUsernames().getOrDefault(state.platform, "");
                state.setCurrentStudent(student.getDisplayName() + (handle.isEmpty() ? "" : " (" + handle + ")"));

                ContestStudentResult result = fetcher.apply(student);
                boolean blocked = result.statusType() == CellStatus.BLOCKED || CodeChefClient.isBlockedReason(result.note());
                state.addSingleResult(result, blocked);
            }
            if (baseByReg != null) {
                Map<String, ContestStudentResult> merged = new LinkedHashMap<>(baseByReg);
                for (ContestStudentResult res : state.copySingleResults()) {
                    merged.put(res.registerNumber(), res);
                }
                state.replaceSingleResults(new ArrayList<>(merged.values()));
            }
            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching " + state.platform + " results.");
        }
    }

    private List<ContestSelection> sortAndDeduplicateSelections(String platform, List<ContestSelection> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<String, ContestSelection> dedup = new LinkedHashMap<>();
        for (ContestSelection item : raw) {
            if (item == null) {
                continue;
            }
            ContestSelection normalized = new ContestSelection(
                    platform,
                    item.contestCode() != null ? item.contestCode().trim() : "",
                    item.contestTitle() != null ? item.contestTitle().trim() : "",
                    item.contestDate() != null ? item.contestDate().trim() : "",
                    item.startTimeSeconds(),
                    item.endTimeSeconds(),
                    item.startIst() != null ? item.startIst().trim() : "",
                    item.endIst() != null ? item.endIst().trim() : ""
            );
            String key = normalized.contestKey();
            if (!key.isEmpty()) {
                dedup.putIfAbsent(key, normalized);
            }
        }

        List<ContestSelection> list = new ArrayList<>(dedup.values());
        list.sort(Comparator
                .comparingLong((ContestSelection c) -> c.startTimeSeconds() > 0 ? c.startTimeSeconds() : Long.MAX_VALUE)
                .thenComparing(c -> c.contestDate() != null ? c.contestDate() : "")
                .thenComparing(ContestSelection::displayTitle));
        return List.copyOf(list);
    }

    private long tryParseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private static final class TaskState {
        private final String taskId;
        private final String jobId;
        private final String platform;
        private final String featureType;
        private final long contestId;
        private final String contestRef;
        private final String contestName;
        private final String contestDate;
        private final String endDate;
        private final List<UnifiedStudent> students;
        private final List<ContestSelection> contests;
        private final int total;

        private String status = "QUEUED";
        private int completed = 0;
        private int blockedCount = 0;
        private String currentStudent = "Waiting in queue...";
        private String errorMessage = null;
        private final List<ContestStudentResult> singleResults = new ArrayList<>();
        private final Map<String, Map<String, ContestStudentResult>> resultsByContest = new LinkedHashMap<>();
        private volatile boolean cancelled = false;
        private volatile Future<?> future = null;
        private CodeChefClient.RunSession codeChefSession = null;
        private Instant updatedAt = Instant.now();
        private volatile Instant lastPolledAt = Instant.now();
        private volatile Instant completedDeliveredAt = null;

        private void markPolled() {
            this.lastPolledAt = Instant.now();
        }

        private void markDeliveredIfNeeded() {
            if (this.completedDeliveredAt == null) {
                this.completedDeliveredAt = Instant.now();
            }
        }

        private void setFuture(Future<?> future) {
            this.future = future;
            if (cancelled && future != null) {
                future.cancel(true);
            }
        }

        private void cancel() {
            this.cancelled = true;
            Future<?> running = this.future;
            if (running != null) {
                running.cancel(true);
            }
        }

        private TaskState(
                String taskId,
                String jobId,
                String platform,
                String featureType,
                long contestId,
                String contestRef,
                String contestName,
                String contestDate,
                String endDate,
                List<UnifiedStudent> students,
                List<ContestSelection> contests,
                int total,
                Map<String, Map<String, ContestStudentResult>> baseByContest
        ) {
            this.taskId = taskId;
            this.jobId = jobId;
            this.platform = platform;
            this.featureType = featureType;
            this.contestId = contestId;
            this.contestRef = contestRef;
            this.contestName = contestName;
            this.contestDate = contestDate;
            this.endDate = endDate;
            this.students = List.copyOf(students);
            this.contests = List.copyOf(contests);
            this.total = total;

            for (ContestSelection c : this.contests) {
                Map<String, ContestStudentResult> existing = baseByContest != null
                        ? baseByContest.get(c.contestKey())
                        : null;
                this.resultsByContest.put(c.contestKey(), existing != null ? new LinkedHashMap<>(existing) : new LinkedHashMap<>());
            }
        }

        synchronized void setCodeChefSession(CodeChefClient.RunSession session) {
            this.codeChefSession = session;
        }

        synchronized void markRunning() {
            this.status = "RUNNING";
            this.updatedAt = Instant.now();
        }

        synchronized void setCurrentStudent(String currentStudent) {
            this.currentStudent = currentStudent;
            this.updatedAt = Instant.now();
        }

        synchronized void recordMultiContestResults(String registerNumber, Map<String, ContestStudentResult> perContest) {
            boolean anyBlocked = false;
            for (Map.Entry<String, ContestStudentResult> entry : perContest.entrySet()) {
                ContestStudentResult res = entry.getValue();
                resultsByContest
                        .computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>())
                        .put(registerNumber, res);
                if (res.statusType() == CellStatus.BLOCKED || CodeChefClient.isBlockedReason(res.note())) {
                    anyBlocked = true;
                }
            }
            this.completed++;
            if (anyBlocked) {
                this.blockedCount++;
            }
            this.updatedAt = Instant.now();
        }

        synchronized void putSingleContestCell(String contestKey, String registerNumber, ContestStudentResult result) {
            resultsByContest
                    .computeIfAbsent(contestKey, ignored -> new LinkedHashMap<>())
                    .put(registerNumber, result);
            this.updatedAt = Instant.now();
        }

        synchronized void addSingleResult(ContestStudentResult result, boolean blocked) {
            this.singleResults.add(result);
            this.completed++;
            if (blocked) {
                this.blockedCount++;
            }
            this.updatedAt = Instant.now();
        }

        synchronized void replaceSingleResults(List<ContestStudentResult> updated) {
            this.singleResults.clear();
            this.singleResults.addAll(updated);
            this.updatedAt = Instant.now();
        }

        synchronized List<ContestStudentResult> copySingleResults() {
            return List.copyOf(singleResults);
        }

        synchronized Map<String, Map<String, ContestStudentResult>> copyResultsByContestMap() {
            Map<String, Map<String, ContestStudentResult>> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, ContestStudentResult>> entry : resultsByContest.entrySet()) {
                copy.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
            }
            return copy;
        }

        synchronized void markCompleted() {
            this.status = "COMPLETED";
            this.currentStudent = "Done";
            this.updatedAt = Instant.now();
        }

        synchronized void markFailed(String message) {
            this.status = "FAILED";
            this.errorMessage = message;
            this.updatedAt = Instant.now();
        }

        synchronized boolean isTerminal() {
            return "COMPLETED".equals(status) || "FAILED".equals(status);
        }

        synchronized FetchTaskStatus snapshot() {
            if ("CONTEST".equals(featureType) && !contests.isEmpty()) {
                int retryablePairs = 0;
                int contestsDone = 0;
                Map<String, List<ContestStudentResult>> exportedByContest = new LinkedHashMap<>();

                for (ContestSelection c : contests) {
                    Map<String, ContestStudentResult> byReg = resultsByContest.getOrDefault(c.contestKey(), Map.of());
                    List<ContestStudentResult> ordered = new ArrayList<>();
                    for (UnifiedStudent s : students) {
                        ContestStudentResult res = byReg.get(s.getRegisterNumber());
                        if (res != null) {
                            ordered.add(res);
                            if (res.statusType() != null && res.statusType().isRetryable()) {
                                retryablePairs++;
                            }
                        }
                    }
                    exportedByContest.put(c.contestKey(), List.copyOf(ordered));
                    boolean allStudentsDone = ordered.size() >= students.size();
                    boolean anyRetryable = ordered.stream().anyMatch(r -> r.statusType() != null && r.statusType().isRetryable());
                    if ("COMPLETED".equals(status) || (allStudentsDone && !anyRetryable)) {
                        contestsDone++;
                    }
                }

                List<ContestStudentResult> firstResults = exportedByContest.getOrDefault(contests.get(0).contestKey(), List.of());
                Integer etaSeconds = (codeChefSession != null && "RUNNING".equals(status))
                        ? codeChefSession.estimateEtaSeconds(Math.max(0, total - completed))
                        : null;
                return new FetchTaskStatus(
                        taskId, jobId, platform, featureType, status,
                        completed, blockedCount, retryablePairs, total, currentStudent,
                        contestId, contestName, contestDate, endDate,
                        firstResults, errorMessage,
                        contests, contestsDone, contests.size(), exportedByContest, etaSeconds
                );
            }

            int retryable = 0;
            for (ContestStudentResult res : singleResults) {
                if (res.statusType() != null && res.statusType().isRetryable()) {
                    retryable++;
                }
            }
            return new FetchTaskStatus(
                    taskId, jobId, platform, featureType, status,
                    completed, blockedCount, retryable, total, currentStudent,
                    contestId, contestName, contestDate, endDate,
                    List.copyOf(singleResults), errorMessage
            );
        }
    }
}
