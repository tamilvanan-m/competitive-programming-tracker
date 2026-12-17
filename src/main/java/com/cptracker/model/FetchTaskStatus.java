package com.cptracker.model;

import java.util.List;

/**
 * Progress snapshot returned when the browser polls /api/progress/{taskId}.
 */
public record FetchTaskStatus(
        String taskId,
        String jobId,
        String status,
        int completed,
        int total,
        String currentStudent,
        long contestId,
        String contestName,
        String contestDate,
        List<ContestStudentResult> results,
        String errorMessage
) {
}
