package com.cptracker.model;

import java.util.List;
import java.util.Map;

/**
 * Response returned after validating and parsing an uploaded Excel workbook.
 */
public record ParseResult(
        String jobId,
        String filename,
        List<String> selectedPlatforms,
        List<UnifiedStudent> students,
        Map<String, Integer> sheetCounts,
        List<String> warnings
) {
}
