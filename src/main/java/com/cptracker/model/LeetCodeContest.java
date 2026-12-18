package com.cptracker.model;

/**
 * Summary of a LeetCode contest starting on a given IST date.
 */
public record LeetCodeContest(
        String titleSlug,
        String title,
        long startTimeSeconds,
        String startTimeIst,
        long durationSeconds
) {
}
