package com.cptracker.model;

/**
 * Holds a student's rating and all-time solved problem count on one platform for ranking.
 */
public record StudentPlatformStats(
        String registerNumber,
        String studentName,
        String platform,
        String handle,
        Double rating,
        Integer totalSolved,
        boolean hasRating,
        boolean error,
        String note
) {
    public static StudentPlatformStats error(
            String registerNumber,
            String studentName,
            String platform,
            String handle,
            String note
    ) {
        return new StudentPlatformStats(registerNumber, studentName, platform, handle, null, null, false, true, note);
    }
}
