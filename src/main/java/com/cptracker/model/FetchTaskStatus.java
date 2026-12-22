package com.cptracker.model;

import java.util.List;
import java.util.Map;

/**
 * Progress snapshot returned when the browser polls /api/progress/{taskId}.
 */
public record FetchTaskStatus(
        String taskId,
        String jobId,
        String platform,
        String featureType,
        String status,
        int completed,
        int blockedCount,
        int retryableCount,
        int total,
        String currentStudent,
        long contestId,
        String contestName,
        String contestDate,
        String endDate,
        List<ContestStudentResult> results,
        String errorMessage,
        List<ContestSelection> contests,
        int contestsProcessed,
        int contestsTotal,
        Map<String, List<ContestStudentResult>> resultsByContest,
        Integer etaSeconds,
        int queuePosition
) {
    /**
     * Backwards-compatible constructor without queuePosition.
     */
    public FetchTaskStatus(
            String taskId,
            String jobId,
            String platform,
            String featureType,
            String status,
            int completed,
            int blockedCount,
            int retryableCount,
            int total,
            String currentStudent,
            long contestId,
            String contestName,
            String contestDate,
            String endDate,
            List<ContestStudentResult> results,
            String errorMessage,
            List<ContestSelection> contests,
            int contestsProcessed,
            int contestsTotal,
            Map<String, List<ContestStudentResult>> resultsByContest,
            Integer etaSeconds
    ) {
        this(
                taskId, jobId, platform, featureType, status, completed, blockedCount, retryableCount,
                total, currentStudent, contestId, contestName, contestDate, endDate, results, errorMessage,
                contests, contestsProcessed, contestsTotal, resultsByContest, etaSeconds, 0
        );
    }

    /**
     * Backwards-compatible constructor without live ETA.
     */
    public FetchTaskStatus(
            String taskId,
            String jobId,
            String platform,
            String featureType,
            String status,
            int completed,
            int blockedCount,
            int retryableCount,
            int total,
            String currentStudent,
            long contestId,
            String contestName,
            String contestDate,
            String endDate,
            List<ContestStudentResult> results,
            String errorMessage,
            List<ContestSelection> contests,
            int contestsProcessed,
            int contestsTotal,
            Map<String, List<ContestStudentResult>> resultsByContest
    ) {
        this(
                taskId, jobId, platform, featureType, status, completed, blockedCount, retryableCount,
                total, currentStudent, contestId, contestName, contestDate, endDate, results, errorMessage,
                contests, contestsProcessed, contestsTotal, resultsByContest, null
        );
    }

    /**
     * Backwards-compatible constructor for callers expecting single-contest status fields.
     */
    public FetchTaskStatus(
            String taskId,
            String jobId,
            String platform,
            String featureType,
            String status,
            int completed,
            int blockedCount,
            int retryableCount,
            int total,
            String currentStudent,
            long contestId,
            String contestName,
            String contestDate,
            String endDate,
            List<ContestStudentResult> results,
            String errorMessage
    ) {
        this(
                taskId, jobId, platform, featureType, status, completed, blockedCount, retryableCount,
                total, currentStudent, contestId, contestName, contestDate, endDate, results, errorMessage,
                List.of(), 0, 0, Map.of(), null
        );
    }
}
