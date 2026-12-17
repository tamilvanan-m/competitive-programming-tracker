package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.UnifiedStudent;
import com.cptracker.service.client.CodeforcesClient;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Queues platform fetch jobs in a single-worker background executor so long runs respect API limits and never time out.
 */
@Service
public class PlatformQueueService {

    private final CodeforcesClient codeforcesClient;
    private final JobStorageService jobStorageService;
    private final TrackerProperties properties;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, TaskState> tasks = new ConcurrentHashMap<>();

    public PlatformQueueService(
            CodeforcesClient codeforcesClient,
            JobStorageService jobStorageService,
            TrackerProperties properties
    ) {
        this.codeforcesClient = codeforcesClient;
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
        TaskState state = new TaskState(taskId, jobId, contestId, contestName, contestDate, students.size());
        tasks.put(taskId, state);

        executor.submit(() -> runCodeforcesContestTask(state, students));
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
        executor.shutdownNow();
    }

    private void runCodeforcesContestTask(TaskState state, List<UnifiedStudent> students) {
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
                String handle = student.getUsernames().getOrDefault("Codeforces", "");
                state.setCurrentStudent(student.getDisplayName() + (handle.isEmpty() ? "" : " (" + handle + ")"));

                ContestStudentResult result = codeforcesClient.fetchContestResult(
                        state.contestId,
                        student.getRegisterNumber(),
                        student.getDisplayName(),
                        handle
                );
                state.addResult(result);
            }
            state.markCompleted();
        } catch (Exception ex) {
            state.markFailed("Unexpected error while fetching Codeforces contest results.");
        }
    }

    private static final class TaskState {
        private final String taskId;
        private final String jobId;
        private final long contestId;
        private final String contestName;
        private final String contestDate;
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
                long contestId,
                String contestName,
                String contestDate,
                int total
        ) {
            this.taskId = taskId;
            this.jobId = jobId;
            this.contestId = contestId;
            this.contestName = contestName;
            this.contestDate = contestDate;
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
                    status,
                    completed,
                    total,
                    currentStudent,
                    contestId,
                    contestName,
                    contestDate,
                    List.copyOf(results),
                    errorMessage
            );
        }
    }
}
