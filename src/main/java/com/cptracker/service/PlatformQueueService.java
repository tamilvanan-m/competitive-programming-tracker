package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.UnifiedStudent;
import com.cptracker.service.client.CodeforcesClient;
import com.cptracker.service.client.LeetCodeClient;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
    private final JobStorageService jobStorageService;
    private final TrackerProperties properties;
    private final ExecutorService codeforcesExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService leetcodeExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

    public PlatformQueueService(
            CodeforcesClient codeforcesClient,
            LeetCodeClient leetCodeClient,
            JobStorageService jobStorageService,
            TrackerProperties properties
    ) {
        this.codeforcesClient = codeforcesClient;
        this.leetCodeClient = leetCodeClient;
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
                taskId, jobId, "Codeforces", "CONTEST", contestId, contestName, contestDate, "", students.size()
        );
        tasks.put(taskId, state);

        codeforcesExecutor.submit(() -> runStudentTask(state, students, student -> {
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
                taskId, jobId, "Codeforces", featureType, 0L, label, startDate.toString(), endDate.toString(), students.size()
        );
        tasks.put(taskId, state);

        codeforcesExecutor.submit(() -> runStudentTask(state, students, student -> {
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
                taskId, jobId, "LeetCode", "CONTEST", 0L, contestTitle, contestDate, "", students.size()
        );
        tasks.put(taskId, state);

        leetcodeExecutor.submit(() -> runLeetCodeContestTask(state, titleSlug, contestTitle, contestStartTimeSeconds, students));
        return state.snapshot();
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
    }

    private void runLeetCodeContestTask(
            TaskState state,
            String titleSlug,
            String contestTitle,
            long contestStartTimeSeconds,
            List<UnifiedStudent> students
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
                state.addResult(outcome.result());
            }

            if (anyHistoryPublished) {
                List<ContestStudentResult> finalized = new ArrayList<>(outcomes.size());
                for (LeetCodeClient.ContestCheckOutcome outcome : outcomes) {
                    ContestStudentResult r = outcome.result();
                    if (outcome.usedFallback() && !"Error".equalsIgnoreCase(r.attended())) {
                        // History is published for the contest, and this user had no entry -> definitively did not attend.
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
                state.replaceResults(finalized);
            }

            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching LeetCode results.");
        }
    }

    private void runStudentTask(
            TaskState state,
            List<UnifiedStudent> students,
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

                state.addResult(fetcher.apply(student));
            }
            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching " + state.platform + " results.");
        }
    }

    private static final class TaskState {
        private final String taskId;
        private final String jobId;
        private final String platform;
        private final String featureType;
        private final long contestId;
        private final String contestName;
        private final String contestDate;
        private final String endDate;
        private final int total;

        private String status = "QUEUED";
        private int completed = 0;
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
                String contestName,
                String contestDate,
                String endDate,
                int total
        ) {
            this.taskId = taskId;
            this.jobId = jobId;
            this.platform = platform;
            this.featureType = featureType;
            this.contestId = contestId;
            this.contestName = contestName;
            this.contestDate = contestDate;
            this.endDate = endDate;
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

        synchronized void addResult(ContestStudentResult result) {
            this.results.add(result);
            this.completed = this.results.size();
            this.updatedAt = Instant.now();
        }

        synchronized void replaceResults(List<ContestStudentResult> updated) {
            this.results.clear();
            this.results.addAll(updated);
            this.completed = this.results.size();
            this.updatedAt = Instant.now();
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
            return new FetchTaskStatus(
                    taskId,
                    jobId,
                    platform,
                    featureType,
                    status,
                    completed,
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
