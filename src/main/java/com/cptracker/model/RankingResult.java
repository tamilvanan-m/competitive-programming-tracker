package com.cptracker.model;

import java.util.List;
import java.util.Map;

/**
 * Complete computed rankings for Combined and per-platform views, including partial/failure metadata.
 */
public record RankingResult(
        String metric,
        String metricLabel,
        String startDate,
        String endDate,
        List<String> platforms,
        Map<String, Double> maxRatingByPlatform,
        boolean partial,
        String warningMessage,
        Map<String, Integer> failedCountByPlatform,
        Map<String, Integer> retryableCountByPlatform,
        int totalRetryableCount,
        List<RankingRow> combinedRows,
        Map<String, List<RankingRow>> platformRows
) {
}
