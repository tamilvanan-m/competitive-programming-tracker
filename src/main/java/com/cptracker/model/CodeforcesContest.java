package com.cptracker.model;

/**
 * Summary of a Codeforces contest starting on a given IST date.
 */
public record CodeforcesContest(
        long id,
        String name,
        String phase,
        long startTimeSeconds,
        String startTimeIst,
        long durationSeconds
) {
}
