package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.service.ExcelValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Converts validation, file-size, malformed-request, and I/O errors into clean JSON messages.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final TrackerProperties properties;

    public GlobalExceptionHandler(TrackerProperties properties) {
        this.properties = properties;
    }

    private ResponseEntity<Map<String, Object>> errorResponse(HttpStatus status, String code, String message, String requestId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("code", code);
        body.put("error", message);
        body.put("message", message);
        body.put("requestId", requestId);
        return ResponseEntity.status(status).body(body);
    }

    private String newRequestId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    @ExceptionHandler(ExcelValidationException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(ExcelValidationException ex) {
        String reqId = newRequestId();
        return errorResponse(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage(), reqId);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxSize(MaxUploadSizeExceededException ex) {
        String reqId = newRequestId();
        long maxMb = properties.getMaxFileSizeBytes() / (1024L * 1024L);
        return errorResponse(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "FILE_TOO_LARGE",
                "File is too large. Maximum allowed size is " + maxMb + " MB.",
                reqId
        );
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestPartException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception ex) {
        String reqId = newRequestId();
        return errorResponse(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Invalid or incomplete request parameters.", reqId);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(NoResourceFoundException ex) {
        String reqId = newRequestId();
        return errorResponse(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.", reqId);
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, Object>> handleIoError(IOException ex) {
        String reqId = newRequestId();
        log.warn("Workbook I/O error [requestId={}]: {}", reqId, ex.getMessage(), ex);
        return errorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "WORKBOOK_IO_ERROR",
                "Could not read or write the temporary workbook file. Please try again or re-upload.",
                reqId
        );
    }

    @ExceptionHandler(OutOfMemoryError.class)
    public ResponseEntity<Map<String, Object>> handleOom(OutOfMemoryError ex) {
        String reqId = newRequestId();
        log.error("Server ran low on memory [requestId={}]", reqId, ex);
        return errorResponse(
                HttpStatus.SERVICE_UNAVAILABLE,
                "SERVER_BUSY",
                "The server is busy right now. Please wait a few seconds and try again.",
                reqId
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        String reqId = newRequestId();
        log.error("Unhandled server error [requestId={}]", reqId, ex);
        return errorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "Unexpected server error. Please try again.",
                reqId
        );
    }
}
