package com.cptracker.model;

/**
 * Per-platform live progress snapshot shown while ranking platforms execute in parallel.
 */
public record PlatformProgress(
        String platform,
        String status,
        int doneCount,
        int blockedCount,
        int errorCount,
        int retryableCount,
        int total,
        int remaining,
        String currentStudent,
        String errorMessage
) {
}
