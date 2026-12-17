package com.cptracker.service;

/**
 * Thrown when an uploaded Excel file fails format, size, column, or row checks.
 */
public class ExcelValidationException extends RuntimeException {

    public ExcelValidationException(String message) {
        super(message);
    }
}
