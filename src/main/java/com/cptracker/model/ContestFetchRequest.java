package com.cptracker.model;

/**
 * Request body sent by the browser to start a Codeforces contest fetch task.
 */
public record ContestFetchRequest(
        long contestId,
        String contestName,
        String contestDate
) {
}
