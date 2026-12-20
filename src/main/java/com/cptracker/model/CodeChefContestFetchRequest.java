package com.cptracker.model;

import java.util.List;

/**
 * Request body sent by the browser to start a CodeChef single- or multi-contest fetch task.
 */
public record CodeChefContestFetchRequest(
        String contestCode,
        String contestName,
        String contestDate,
        List<ContestSelection> contests
) {
    public CodeChefContestFetchRequest(String contestCode, String contestName, String contestDate) {
        this(contestCode, contestName, contestDate, null);
    }
}
