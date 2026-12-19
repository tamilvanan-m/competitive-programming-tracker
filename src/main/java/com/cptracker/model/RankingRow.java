package com.cptracker.model;

import java.util.Map;

/**
 * One student row in either a per-platform or combined ranking table.
 */
public record RankingRow(
        int rank,
        String rankDisplay,
        String registerNumber,
        String studentName,
        Map<String, String> handles,
        Map<String, String> rawDisplayByPlatform,
        Map<String, CellStatus> cellStatusByPlatform,
        Map<String, String> hintByPlatform,
        Map<String, Double> scaledByPlatform,
        Double scoreValue,
        String scoreDisplay,
        boolean hasError,
        String notes
) {
}
