package com.cptracker.model;

/**
 * One selected contest entry for single- or multi-contest platform fetch runs.
 */
public record ContestSelection(
        String platform,
        String contestCode,
        String contestTitle,
        String contestDate,
        long startTimeSeconds,
        long endTimeSeconds,
        String startIst,
        String endIst
) {
    /**
     * Stable key used to index per-contest results and retry pairs within a task.
     */
    public String contestKey() {
        String code = contestCode == null ? "" : contestCode.trim();
        if (!code.isEmpty()) {
            return code;
        }
        String title = contestTitle == null ? "" : contestTitle.trim();
        return contestDate != null && !contestDate.isBlank()
                ? contestDate.trim() + ":" + title
                : title;
    }

    public String displayTitle() {
        if (contestTitle != null && !contestTitle.isBlank()) {
            return contestTitle.trim();
        }
        if (contestCode != null && !contestCode.isBlank()) {
            return contestCode.trim();
        }
        return "Contest";
    }
}
