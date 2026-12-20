package com.cptracker.model;

import java.util.List;

/**
 * Request body sent by the browser to start a Codeforces single- or multi-contest fetch task.
 */
public record ContestFetchRequest(
        long contestId,
        String contestName,
        String contestDate,
        List<ContestSelection> contests
) {
    public ContestFetchRequest(long contestId, String contestName, String contestDate) {
        this(contestId, contestName, contestDate, null);
    }
}
