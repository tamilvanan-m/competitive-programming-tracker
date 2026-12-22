package com.cptracker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Holds application limits, temporary storage settings, and platform API pacing settings.
 */
@ConfigurationProperties(prefix = "tracker")
public class TrackerProperties {

    private String tempDir = "temp-jobs";
    private long maxFileSizeBytes = 2L * 1024 * 1024;
    private int maxRowsPerSheet = 200;
    private int maxTotalRows = 600;
    private int uploadRateLimit = 5;
    private int uploadRateWindowSeconds = 60;
    private int jobTtlMinutes = 30;
    private String excelWriter = "streaming";
    private int maxActiveJobs = 5;
    private int codeforcesMaxConcurrentRequests = 1;
    private int leetcodeMaxConcurrentRequests = 1;
    private int codechefMaxConcurrentRequests = 1;
    private int clientMaxRetries = 3;
    private String codeforcesApiBaseUrl = "https://codeforces.com/api";
    private long codeforcesRequestDelayMs = 2100;
    private int codeforcesContestCacheMinutes = 10;
    private String leetcodeApiUrl = "https://leetcode.com/graphql";
    private long leetcodeRequestDelayMs = 1000;
    private int leetcodeContestCacheMinutes = 10;
    private String codechefBaseUrl = "https://www.codechef.com";
    private long codechefRequestDelayMs = 2500;
    private long codechefRequestJitterMs = 500;
    private long codechefMinDelayMs = 2500;
    private long codechefMaxDelayMs = 2500;
    private int codechefSpeedupStreak = 10;
    private double codechefSpeedupFactor = 0.9;
    private int codechefCircuitBreakerLimit = 4;
    private List<Long> codechefBlockBackoffMs = List.of(10_000L, 30_000L, 60_000L);
    private int codechefContestCacheMinutes = 10;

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

    public String getExcelWriter() {
        return excelWriter;
    }

    public void setExcelWriter(String excelWriter) {
        this.excelWriter = excelWriter;
    }

    public int getMaxActiveJobs() {
        return maxActiveJobs;
    }

    public void setMaxActiveJobs(int maxActiveJobs) {
        this.maxActiveJobs = maxActiveJobs;
    }

    public int getCodeforcesMaxConcurrentRequests() {
        return codeforcesMaxConcurrentRequests;
    }

    public void setCodeforcesMaxConcurrentRequests(int codeforcesMaxConcurrentRequests) {
        this.codeforcesMaxConcurrentRequests = codeforcesMaxConcurrentRequests;
    }

    public int getLeetcodeMaxConcurrentRequests() {
        return leetcodeMaxConcurrentRequests;
    }

    public void setLeetcodeMaxConcurrentRequests(int leetcodeMaxConcurrentRequests) {
        this.leetcodeMaxConcurrentRequests = leetcodeMaxConcurrentRequests;
    }

    public int getCodechefMaxConcurrentRequests() {
        return codechefMaxConcurrentRequests;
    }

    public void setCodechefMaxConcurrentRequests(int codechefMaxConcurrentRequests) {
        this.codechefMaxConcurrentRequests = codechefMaxConcurrentRequests;
    }

    public int getClientMaxRetries() {
        return clientMaxRetries;
    }

    public void setClientMaxRetries(int clientMaxRetries) {
        this.clientMaxRetries = clientMaxRetries;
    }

    public String getCodeforcesApiBaseUrl() {
        return codeforcesApiBaseUrl;
    }

    public void setCodeforcesApiBaseUrl(String codeforcesApiBaseUrl) {
        this.codeforcesApiBaseUrl = codeforcesApiBaseUrl;
    }

    public long getCodeforcesRequestDelayMs() {
        return codeforcesRequestDelayMs;
    }

    public void setCodeforcesRequestDelayMs(long codeforcesRequestDelayMs) {
        this.codeforcesRequestDelayMs = codeforcesRequestDelayMs;
    }

    public int getCodeforcesContestCacheMinutes() {
        return codeforcesContestCacheMinutes;
    }

    public void setCodeforcesContestCacheMinutes(int codeforcesContestCacheMinutes) {
        this.codeforcesContestCacheMinutes = codeforcesContestCacheMinutes;
    }

    public String getLeetcodeApiUrl() {
        return leetcodeApiUrl;
    }

    public void setLeetcodeApiUrl(String leetcodeApiUrl) {
        this.leetcodeApiUrl = leetcodeApiUrl;
    }

    public long getLeetcodeRequestDelayMs() {
        return leetcodeRequestDelayMs;
    }

    public void setLeetcodeRequestDelayMs(long leetcodeRequestDelayMs) {
        this.leetcodeRequestDelayMs = leetcodeRequestDelayMs;
    }

    public int getLeetcodeContestCacheMinutes() {
        return leetcodeContestCacheMinutes;
    }

    public void setLeetcodeContestCacheMinutes(int leetcodeContestCacheMinutes) {
        this.leetcodeContestCacheMinutes = leetcodeContestCacheMinutes;
    }

    public String getCodechefBaseUrl() {
        return codechefBaseUrl;
    }

    public void setCodechefBaseUrl(String codechefBaseUrl) {
        this.codechefBaseUrl = codechefBaseUrl;
    }

    public long getCodechefRequestDelayMs() {
        return codechefRequestDelayMs;
    }

    public void setCodechefRequestDelayMs(long codechefRequestDelayMs) {
        this.codechefRequestDelayMs = codechefRequestDelayMs;
    }

    public long getCodechefRequestJitterMs() {
        return codechefRequestJitterMs;
    }

    public void setCodechefRequestJitterMs(long codechefRequestJitterMs) {
        this.codechefRequestJitterMs = codechefRequestJitterMs;
    }

    public long getCodechefMinDelayMs() {
        return codechefMinDelayMs;
    }

    public void setCodechefMinDelayMs(long codechefMinDelayMs) {
        this.codechefMinDelayMs = codechefMinDelayMs;
    }

    public long getCodechefMaxDelayMs() {
        return codechefMaxDelayMs;
    }

    public void setCodechefMaxDelayMs(long codechefMaxDelayMs) {
        this.codechefMaxDelayMs = codechefMaxDelayMs;
    }

    public int getCodechefSpeedupStreak() {
        return codechefSpeedupStreak;
    }

    public void setCodechefSpeedupStreak(int codechefSpeedupStreak) {
        this.codechefSpeedupStreak = codechefSpeedupStreak;
    }

    public double getCodechefSpeedupFactor() {
        return codechefSpeedupFactor;
    }

    public void setCodechefSpeedupFactor(double codechefSpeedupFactor) {
        this.codechefSpeedupFactor = codechefSpeedupFactor;
    }

    public int getCodechefCircuitBreakerLimit() {
        return codechefCircuitBreakerLimit;
    }

    public void setCodechefCircuitBreakerLimit(int codechefCircuitBreakerLimit) {
        this.codechefCircuitBreakerLimit = codechefCircuitBreakerLimit;
    }

    public List<Long> getCodechefBlockBackoffMs() {
        return codechefBlockBackoffMs;
    }

    public void setCodechefBlockBackoffMs(List<Long> codechefBlockBackoffMs) {
        this.codechefBlockBackoffMs = codechefBlockBackoffMs;
    }

    public int getCodechefContestCacheMinutes() {
        return codechefContestCacheMinutes;
    }

    public void setCodechefContestCacheMinutes(int codechefContestCacheMinutes) {
        this.codechefContestCacheMinutes = codechefContestCacheMinutes;
    }
}
