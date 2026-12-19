package com.cptracker.model;

import java.util.List;
import java.util.Map;

/**
 * Progress snapshot returned when polling a background ranking task, including per-platform progress.
 */
public record RankingTaskStatus(
        String taskId,
        String jobId,
        String status,
        int completed,
        int blockedCount,
        int retryableCount,
        int total,
        String currentStep,
        String metric,
        String startDate,
        String endDate,
        List<String> platforms,
        Map<String, PlatformProgress> platformProgress,
        RankingResult ranking,
        String errorMessage
) {
}
