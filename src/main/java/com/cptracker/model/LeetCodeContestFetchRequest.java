package com.cptracker.model;

/**
 * Request body sent by the browser to start a LeetCode contest fetch task.
 */
public record LeetCodeContestFetchRequest(
        String titleSlug,
        String contestTitle,
        String contestDate,
        long startTimeSeconds
) {
}
