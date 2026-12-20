package com.cptracker.model;

import java.util.List;

/**
 * Request body sent by the browser to start a LeetCode single- or multi-contest fetch task.
 */
public record LeetCodeContestFetchRequest(
        String titleSlug,
        String contestTitle,
        String contestDate,
        long startTimeSeconds,
        List<ContestSelection> contests
) {
    public LeetCodeContestFetchRequest(String titleSlug, String contestTitle, String contestDate, long startTimeSeconds) {
        this(titleSlug, contestTitle, contestDate, startTimeSeconds, null);
    }
}
