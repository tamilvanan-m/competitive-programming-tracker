package com.cptracker.controller;

import com.cptracker.service.JobStorageService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight health endpoint exposing runtime memory and active job count without any student data.
 */
@RestController
public class HealthController {

    private final JobStorageService jobStorageService;

    public HealthController(JobStorageService jobStorageService) {
        this.jobStorageService = jobStorageService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        Runtime rt = Runtime.getRuntime();
        long freeMb = rt.freeMemory() / (1024L * 1024L);
        long totalMb = rt.totalMemory() / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        long usableFreeMb = Math.max(0L, (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024L * 1024L));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("freeMemoryMb", usableFreeMb);
        body.put("jvmFreeMemoryMb", freeMb);
        body.put("jvmTotalMemoryMb", totalMb);
        body.put("jvmMaxMemoryMb", maxMb);
        body.put("activeJobs", jobStorageService.countActiveJobs());
        body.put("jobTtlMinutes", jobStorageService.getJobTtlMinutes());
        return ResponseEntity.ok(body);
    }
}
