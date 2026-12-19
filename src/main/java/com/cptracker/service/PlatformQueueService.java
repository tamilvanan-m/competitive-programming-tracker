package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Queues platform fetch jobs in per-platform single-worker executors so long runs respect rate limits and never time out.
 */
@Service
public class PlatformQueueService {

    private final CodeforcesClient codeforcesClient;
    private final LeetCodeClient leetCodeClient;
    private final CodeChefClient codeChefClient;
    private final JobStorageService jobStorageService;
    private final TrackerProperties properties;
    private final ExecutorService codeforcesExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService leetcodeExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService codechefExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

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
    }

    /**
     * Enqueues a background Codeforces contest fetch for all students and returns the task ID immediately.
     */
    public FetchTaskStatus enqueueCodeforcesContest(
            String jobId,
            String contestDate,
            long contestId,
            String contestName,
            List<UnifiedStudent> students
    ) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskState state = new TaskState(
                taskId, jobId, "Codeforces", "CONTEST", contestId, String.valueOf(contestId),
                contestName, contestDate, "", students, students.size()
        );
        tasks.put(taskId, state);

        codeforcesExecutor.submit(() -> runStudentTask(state, students, null, student -> {
            String handle = student.getUsernames().getOrDefault("Codeforces", "");
            return codeforcesClient.fetchContestResult(
                    contestId,
                    student.getRegisterNumber(),
                    student.getDisplayName(),
                    handle
            );
        }));
        return state.snapshot();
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
        String taskId = UUID.randomUUID().toString().replace("-", "");
        String featureType = startDate.equals(endDate) ? "DATE" : "RANGE";
        String label = startDate.equals(endDate)
                ? startDate + " Solved"
                : startDate + " to " + endDate + " Solved";
        TaskState state = new TaskState(
                taskId, jobId, "Codeforces", featureType, 0L, "", label, startDate.toString(), endDate.toString(),
                students, students.size()
        );
        tasks.put(taskId, state);

        codeforcesExecutor.submit(() -> runStudentTask(state, students, null, student -> {
            String handle = student.getUsernames().getOrDefault("Codeforces", "");
            return codeforcesClient.fetchSolvedInIstRange(
                    startDate,
                    endDate,
                    student.getRegisterNumber(),
                    student.getDisplayName(),
                    handle
            );
        }));
        return state.snapshot();
    }

    /**
     * Enqueues a background LeetCode contest fetch with recent-submission fallback.
     */
    public FetchTaskStatus enqueueLeetCodeContest(
            String jobId,
            String contestDate,
            String titleSlug,
            String contestTitle,
            long contestStartTimeSeconds,
            List<UnifiedStudent> students
    ) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskState state = new TaskState(
                taskId, jobId, "LeetCode", "CONTEST", contestStartTimeSeconds, titleSlug,
                contestTitle, contestDate, "", students, students.size()
        );
        tasks.put(taskId, state);

        leetcodeExecutor.submit(() -> runLeetCodeContestTask(state, titleSlug, contestTitle, contestStartTimeSeconds, students, null));
        return state.snapshot();
    }

    /**
     * Enqueues a background CodeChef contest fetch using CodeChef's public profile history.
     */
    public FetchTaskStatus enqueueCodeChefContest(
            String jobId,
            String contestDate,
            String contestCode,
            String contestName,
            List<UnifiedStudent> students
    ) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        TaskState state = new TaskState(
                taskId, jobId, "CodeChef", "CONTEST", 0L, contestCode,
                contestName, contestDate, "", students, students.size()
        );
        tasks.put(taskId, state);

        codechefExecutor.submit(() -> {
            Map<String, CodeChefClient.ProfileFetchResult> runProfileCache = new HashMap<>();
            runStudentTask(state, students, null, student ->
                    codeChefClient.fetchContestResult(
                            contestCode,
                            contestName,
                            student.getRegisterNumber(),
                            student.getDisplayName(),
                            student.getUsernames().getOrDefault("CodeChef", ""),
                            runProfileCache
                    )
            );
        });
        return state.snapshot();
    }

    /**
     * Submits work to the single-thread queue for the given platform so platforms run in parallel without shared locks.
     */
    public void submitPlatformTask(String platform, Runnable work) {
        if ("Codeforces".equals(platform)) {
            codeforcesExecutor.submit(work);
        } else if ("LeetCode".equals(platform)) {
            leetcodeExecutor.submit(work);
        } else {
            codechefExecutor.submit(work);
        }
    }

    /**
     * Re-runs only retryable (BLOCKED / TEMP_ERROR) students, keeping permanent errors and succeeded cells untouched.
     */
    public FetchTaskStatus enqueueRetryFailed(String jobId, String previousTaskId) {
        TaskState prev = tasks.get(previousTaskId);
        if (prev == null || !jobId.equals(prev.jobId) || !"COMPLETED".equals(prev.status)) {
            return null;
        }

        List<ContestStudentResult> previousResults = prev.copyResults();
        Map<String, ContestStudentResult> baseByReg = new LinkedHashMap<>();
        List<UnifiedStudent> retryStudents = new ArrayList<>();

        Map<String, UnifiedStudent> studentsByReg = new LinkedHashMap<>();
        for (UnifiedStudent s : prev.students) {
            studentsByReg.put(s.getRegisterNumber(), s);
        }

        for (ContestStudentResult res : previousResults) {
            baseByReg.put(res.registerNumber(), res);
            boolean retryable = res.statusType() != null && res.statusType().isRetryable();
            if (retryable) {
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
                prev.contestName, prev.contestDate, prev.endDate, prev.students, retryStudents.size()
        );
        tasks.put(retryTaskId, retryState);

        if ("CodeChef".equals(prev.platform)) {
            codechefExecutor.submit(() -> {
                Map<String, CodeChefClient.ProfileFetchResult> runProfileCache = new HashMap<>();
                runStudentTask(retryState, retryStudents, baseByReg, student ->
                        codeChefClient.fetchContestResult(
                                prev.contestRef,
                                prev.contestName,
                                student.getRegisterNumber(),
                                student.getDisplayName(),
                                student.getUsernames().getOrDefault("CodeChef", ""),
                                runProfileCache
                        )
                );
            });
        } else if ("LeetCode".equals(prev.platform)) {
            leetcodeExecutor.submit(() -> runLeetCodeContestTask(
                    retryState, prev.contestRef, prev.contestName, prev.contestId, retryStudents, baseByReg
            ));
        } else if ("CONTEST".equals(prev.featureType)) {
            codeforcesExecutor.submit(() -> runStudentTask(retryState, retryStudents, baseByReg, student ->
                    codeforcesClient.fetchContestResult(
                            prev.contestId,
                            student.getRegisterNumber(),
                            student.getDisplayName(),
                            student.getUsernames().getOrDefault("Codeforces", "")
                    )
            ));
        } else {
            LocalDate start = LocalDate.parse(prev.contestDate);
            LocalDate end = prev.endDate != null && !prev.endDate.isBlank() ? LocalDate.parse(prev.endDate) : start;
            codeforcesExecutor.submit(() -> runStudentTask(retryState, retryStudents, baseByReg, student ->
                    codeforcesClient.fetchSolvedInIstRange(
                            start,
                            end,
                            student.getRegisterNumber(),
                            student.getDisplayName(),
                            student.getUsernames().getOrDefault("Codeforces", "")
                    )
            ));
        }

        return retryState.snapshot();
    }

    /**
     * Returns the current progress snapshot for a queued/running/completed task, or null if not found.
     */
    public FetchTaskStatus getProgress(String taskId) {
        TaskState state = tasks.get(taskId);
        return state != null ? state.snapshot() : null;
    }

    /**
     * Removes any task results belonging to a deleted upload job.
     */
    public void removeTasksForJob(String jobId) {
        tasks.entrySet().removeIf(entry -> entry.getValue().jobId.equals(jobId));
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
        codeforcesExecutor.shutdownNow();
        leetcodeExecutor.shutdownNow();
        codechefExecutor.shutdownNow();
    }

    private void runLeetCodeContestTask(
            TaskState state,
            String titleSlug,
            String contestTitle,
            long contestStartTimeSeconds,
            List<UnifiedStudent> students,
            Map<String, ContestStudentResult> baseByReg
    ) {
        state.markRunning();
        try {
            LeetCodeClient.ContestDetail detail = leetCodeClient.fetchContestDetail(titleSlug);
            long effectiveStart = detail != null ? detail.startTimeSeconds() : contestStartTimeSeconds;

            List<LeetCodeClient.ContestCheckOutcome> outcomes = new ArrayList<>();
            boolean anyHistoryPublished = false;

            for (UnifiedStudent student : students) {
                if (Thread.currentThread().isInterrupted()) {
                    state.markFailed("Task was interrupted.");
                    return;
                }
                if (jobStorageService.getJobDir(state.jobId) == null) {
                    state.markFailed("Upload session was cleared or expired.");
                    return;
                }

                jobStorageService.touchJob(state.jobId);
                String username = student.getUsernames().getOrDefault("LeetCode", "");
                state.setCurrentStudent(student.getDisplayName() + (username.isEmpty() ? "" : " (" + username + ")"));

                LeetCodeClient.ContestCheckOutcome outcome = leetCodeClient.fetchContestCheck(
                        detail,
                        contestTitle,
                        effectiveStart,
                        student.getRegisterNumber(),
                        student.getDisplayName(),
                        username
                );
                if (outcome.historyPublishedForContest()) {
                    anyHistoryPublished = true;
                }
                outcomes.add(outcome);
                ContestStudentResult res = outcome.result();
                state.addProgressResult(res, res.statusType() == CellStatus.BLOCKED);
            }

            if (anyHistoryPublished) {
                List<ContestStudentResult> finalized = new ArrayList<>(outcomes.size());
                for (LeetCodeClient.ContestCheckOutcome outcome : outcomes) {
                    ContestStudentResult r = outcome.result();
                    if (outcome.usedFallback() && !"Error".equalsIgnoreCase(r.attended())) {
                        finalized.add(new ContestStudentResult(
                                r.registerNumber(),
                                r.studentName(),
                                r.handle(),
                                "No",
                                "NA",
                                "Verified: did not attend contest"
                        ));
                    } else {
                        finalized.add(r);
                    }
                }
                state.replaceResultsKeepCounts(mergeWithBase(baseByReg, finalized));
            } else if (baseByReg != null) {
                state.replaceResultsKeepCounts(mergeWithBase(baseByReg, state.copyResults()));
            }

            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching LeetCode results.");
        }
    }

    private void runStudentTask(
            TaskState state,
            List<UnifiedStudent> students,
            Map<String, ContestStudentResult> baseByReg,
            Function<UnifiedStudent, ContestStudentResult> fetcher
    ) {
        state.markRunning();
        try {
            for (UnifiedStudent student : students) {
                if (Thread.currentThread().isInterrupted()) {
                    state.markFailed("Task was interrupted.");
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
                state.addProgressResult(result, blocked);
            }
            if (baseByReg != null) {
                state.replaceResultsKeepCounts(mergeWithBase(baseByReg, state.copyResults()));
            }
            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching " + state.platform + " results.");
        }
    }

    private List<ContestStudentResult> mergeWithBase(
            Map<String, ContestStudentResult> baseByReg,
            List<ContestStudentResult> retried
    ) {
        if (baseByReg == null) {
            return retried;
        }
        Map<String, ContestStudentResult> merged = new LinkedHashMap<>(baseByReg);
        for (ContestStudentResult res : retried) {
            merged.put(res.registerNumber(), res);
        }
        return new ArrayList<>(merged.values());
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
        private final int total;

        private String status = "QUEUED";
        private int completed = 0;
        private int blockedCount = 0;
        private String currentStudent = "Waiting in queue...";
        private String errorMessage = null;
        private final List<ContestStudentResult> results = new ArrayList<>();
        private Instant updatedAt = Instant.now();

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
                int total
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
            this.total = total;
        }

        synchronized void markRunning() {
            this.status = "RUNNING";
            this.updatedAt = Instant.now();
        }

        synchronized void setCurrentStudent(String currentStudent) {
            this.currentStudent = currentStudent;
            this.updatedAt = Instant.now();
        }

        synchronized void addProgressResult(ContestStudentResult result, boolean blocked) {
            this.results.add(result);
            this.completed++;
            if (blocked) {
                this.blockedCount++;
            }
            this.updatedAt = Instant.now();
        }

        synchronized void replaceResultsKeepCounts(List<ContestStudentResult> updated) {
            this.results.clear();
            this.results.addAll(updated);
            this.updatedAt = Instant.now();
        }

        synchronized List<ContestStudentResult> copyResults() {
            return List.copyOf(results);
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
            int retryable = 0;
            for (ContestStudentResult res : results) {
                if (res.statusType() != null && res.statusType().isRetryable()) {
                    retryable++;
                }
            }
            return new FetchTaskStatus(
                    taskId,
                    jobId,
                    platform,
                    featureType,
                    status,
                    completed,
                    blockedCount,
                    retryable,
                    total,
                    currentStudent,
                    contestId,
                    contestName,
                    contestDate,
                    endDate,
                    List.copyOf(results),
                    errorMessage
            );
        }
    }
}
