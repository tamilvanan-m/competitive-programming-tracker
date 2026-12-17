package com.cptracker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Holds application limits and temporary storage settings from application.properties.
 */
@ConfigurationProperties(prefix = "tracker")
public class TrackerProperties {

    private String tempDir = "temp-jobs";
    private long maxFileSizeBytes = 2L * 1024 * 1024;
    private int maxRowsPerSheet = 200;
    private int maxTotalRows = 600;
    private int uploadRateLimit = 5;
    private int uploadRateWindowSeconds = 60;
    private int jobTtlMinutes = 15;

    public String getTempDir() {
        return tempDir;
    }

    public void setTempDir(String tempDir) {
        this.tempDir = tempDir;
    }

    public long getMaxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    public void setMaxFileSizeBytes(long maxFileSizeBytes) {
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    public int getMaxRowsPerSheet() {
        return maxRowsPerSheet;
    }

    public void setMaxRowsPerSheet(int maxRowsPerSheet) {
        this.maxRowsPerSheet = maxRowsPerSheet;
    }

    public int getMaxTotalRows() {
        return maxTotalRows;
    }

    public void setMaxTotalRows(int maxTotalRows) {
        this.maxTotalRows = maxTotalRows;
    }

    public int getUploadRateLimit() {
        return uploadRateLimit;
    }

    public void setUploadRateLimit(int uploadRateLimit) {
        this.uploadRateLimit = uploadRateLimit;
    }

    public int getUploadRateWindowSeconds() {
        return uploadRateWindowSeconds;
    }

    public void setUploadRateWindowSeconds(int uploadRateWindowSeconds) {
        this.uploadRateWindowSeconds = uploadRateWindowSeconds;
    }

    public int getJobTtlMinutes() {
        return jobTtlMinutes;
    }

    public void setJobTtlMinutes(int jobTtlMinutes) {
        this.jobTtlMinutes = jobTtlMinutes;
    }
}
