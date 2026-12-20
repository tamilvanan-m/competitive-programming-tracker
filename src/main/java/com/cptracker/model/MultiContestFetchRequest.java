package com.cptracker.model;

import java.util.List;

/**
 * Batch request body to start parallel multi-contest fetch tasks across one or more platforms.
 */
public record MultiContestFetchRequest(
        List<ContestSelection> contests
) {
}
