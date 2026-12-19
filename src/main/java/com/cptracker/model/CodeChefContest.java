package com.cptracker.model;

/**
 * Summary of a CodeChef contest starting on a given IST date.
 */
public record CodeChefContest(
        String code,
        String name,
        long startTimeSeconds,
        String startTimeIst,
        long durationSeconds
) {
}
