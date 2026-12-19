package com.cptracker.model;

import java.util.List;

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
        String errorMessage
) {
}
