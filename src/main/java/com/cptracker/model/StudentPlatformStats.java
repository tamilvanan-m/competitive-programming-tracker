package com.cptracker.model;

/**
 * Holds a student's rating and solved problem count on one platform for ranking, along with cell status.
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
        CellStatus statusType,
        String hint,
        String note
) {
    public StudentPlatformStats(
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
        this(
                registerNumber,
                studentName,
                platform,
                handle,
                rating,
                totalSolved,
                hasRating,
                error,
                error ? CellStatus.TEMP_ERROR : CellStatus.SUCCESS,
                error ? note : "",
                note
        );
    }

    public static StudentPlatformStats error(
            String registerNumber,
            String studentName,
            String platform,
            String handle,
            CellStatus statusType,
            String hint,
            String note
    ) {
        return new StudentPlatformStats(
                registerNumber, studentName, platform, handle,
                null, null, false, true, statusType, hint, note
        );
    }

    public static StudentPlatformStats error(
            String registerNumber,
            String studentName,
            String platform,
            String handle,
            String note
    ) {
        return error(registerNumber, studentName, platform, handle, CellStatus.TEMP_ERROR, "Temporary error", note);
    }
}
