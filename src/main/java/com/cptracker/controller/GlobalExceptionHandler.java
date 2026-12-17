package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.service.ExcelValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * Converts validation and file-size exceptions into clean JSON error responses.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private final TrackerProperties properties;

    public GlobalExceptionHandler(TrackerProperties properties) {
        this.properties = properties;
    }

    @ExceptionHandler(ExcelValidationException.class)
    public ResponseEntity<Map<String, String>> handleValidation(ExcelValidationException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleMaxSize(MaxUploadSizeExceededException ex) {
        long maxMb = properties.getMaxFileSizeBytes() / (1024L * 1024L);
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("error", "File is too large. Maximum allowed size is " + maxMb + " MB."));
    }
}
