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
        String errorMessage,
        Integer etaSeconds
) {
    public PlatformProgress(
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
        this(platform, status, doneCount, blockedCount, errorCount, retryableCount, total, remaining, currentStudent, errorMessage, null);
    }
}
