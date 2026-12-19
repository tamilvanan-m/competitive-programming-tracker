package com.cptracker.model;

/**
 * Request body sent by the browser to start a CodeChef contest fetch task.
 */
public record CodeChefContestFetchRequest(
        String contestCode,
        String contestName,
        String contestDate
) {
}
