package com.cptracker.model;

/**
 * Request body sent by the browser to start a Particular Date or Date Range fetch.
 */
public record DateRangeFetchRequest(
        String startDate,
        String endDate
) {
}
