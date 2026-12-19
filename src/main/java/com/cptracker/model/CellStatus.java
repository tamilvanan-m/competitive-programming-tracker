package com.cptracker.model;

/**
 * Classification of an individual cell's fetch outcome for accurate UI hints and retry eligibility.
 */
public enum CellStatus {
    SUCCESS,
    BLOCKED,
    TEMP_ERROR,
    INVALID_USER,
    INCOMPLETE;

    /**
     * Only temporary network failures and rate-limit/bot blocks should be retried automatically.
     */
    public boolean isRetryable() {
        return this == BLOCKED || this == TEMP_ERROR;
    }

    public boolean isFailure() {
        return this != SUCCESS;
    }
}
