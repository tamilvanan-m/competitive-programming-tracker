package com.cptracker.model;

import java.util.List;

/**
 * Request body sent by the browser to start a ranking computation task.
 */
public record RankingRequest(
        List<String> platforms,
        String metric,
        String startDate,
        String endDate
) {
}
