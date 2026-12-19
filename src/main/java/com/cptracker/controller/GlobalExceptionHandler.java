package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.service.ExcelValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.io.IOException;
import java.util.Map;

/**
 * Converts validation, file-size, malformed-request, and I/O errors into clean JSON messages.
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

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestPartException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<Map<String, String>> handleBadRequest(Exception ex) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", "Invalid or incomplete request parameters."));
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> handleIoError(IOException ex) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "Could not process the temporary workbook file. Please try uploading again."));
    }
}
