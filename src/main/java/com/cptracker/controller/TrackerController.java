package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.ParseResult;
import com.cptracker.service.ExcelParserService;
import com.cptracker.service.ExcelValidationException;
import com.cptracker.service.JobStorageService;
import com.cptracker.service.UploadRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * REST controller for uploading Excel files, downloading the sample template, and clearing temp jobs.
 */
@RestController
@RequestMapping("/api")
public class TrackerController {

    private final ExcelParserService excelParserService;
    private final JobStorageService jobStorageService;
    private final UploadRateLimiter uploadRateLimiter;
    private final TrackerProperties properties;

    public TrackerController(
            ExcelParserService excelParserService,
            JobStorageService jobStorageService,
            UploadRateLimiter uploadRateLimiter,
            TrackerProperties properties
    ) {
        this.excelParserService = excelParserService;
        this.jobStorageService = jobStorageService;
        this.uploadRateLimiter = uploadRateLimiter;
        this.properties = properties;
    }

    /**
     * Validates an uploaded .xlsx file, stores it in an isolated folder, and returns matched students.
     */
    @PostMapping("/upload")
    public ResponseEntity<?> uploadExcel(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "platforms", required = false) List<String> platforms,
            HttpServletRequest request
    ) throws IOException {
        String clientIp = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
        UploadRateLimiter.RateLimitResult limit = uploadRateLimiter.tryAcquire(clientIp);
        if (!limit.allowed()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(
                    Map.of("error", "Upload limit reached (max " + properties.getUploadRateLimit()
                            + " uploads per minute). Please wait " + limit.retryAfterSeconds() + " second(s) and try again.")
            );
        }

        List<String> selectedPlatforms = filterSupportedPlatforms(platforms);
        if (selectedPlatforms.isEmpty()) {
            throw new ExcelValidationException("Please select at least one platform.");
        }

        if (file == null || file.isEmpty()) {
            throw new ExcelValidationException("Please choose a non-empty .xlsx file to upload.");
        }

        String originalName = file.getOriginalFilename() != null
                ? Path.of(file.getOriginalFilename()).getFileName().toString()
                : "";

        JobStorageService.JobWorkspace workspace = jobStorageService.createJobWorkspace();
        try {
            file.transferTo(workspace.inputFile());
            ParseResult result = excelParserService.parse(
                    workspace.jobId(),
                    originalName,
                    workspace.inputFile(),
                    selectedPlatforms
            );
            return ResponseEntity.ok(result);
        } catch (RuntimeException | IOException ex) {
            jobStorageService.deleteJob(workspace.jobId());
            throw ex;
        }
    }

    /**
     * Immediately deletes a user's isolated temporary folder when they clear or reset.
     */
    @DeleteMapping("/jobs/{jobId}")
    public ResponseEntity<Map<String, String>> deleteJob(@PathVariable String jobId) {
        jobStorageService.deleteJob(jobId);
        return ResponseEntity.ok(Map.of("status", "deleted"));
    }

    /**
     * Generates an in-memory sample .xlsx workbook showing the expected sheets and columns.
     */
    @GetMapping("/sample-template")
    public ResponseEntity<byte[]> downloadSampleTemplate() throws IOException {
        Map<String, List<List<String>>> sampleData = Map.of(
                "Codeforces", List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_cf_1"),
                        List.of("24DEMO002", "Sample Student Two", "demo_cf_2")
                ),
                "LeetCode", List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_lc_1"),
                        List.of("24DEMO002", "Sample Student Two", "demo_lc_2")
                ),
                "CodeChef", List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_cc_1"),
                        List.of("24DEMO002", "Sample Student Two", "demo_cc_2")
                )
        );

        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String platform : ExcelParserService.SUPPORTED_PLATFORMS) {
                Sheet sheet = workbook.createSheet(platform);
                Row header = sheet.createRow(0);
                for (int i = 0; i < ExcelParserService.REQUIRED_COLUMNS.size(); i++) {
                    header.createCell(i).setCellValue(ExcelParserService.REQUIRED_COLUMNS.get(i));
                }

                List<List<String>> rows = sampleData.get(platform);
                for (int r = 0; r < rows.size(); r++) {
                    Row dataRow = sheet.createRow(r + 1);
                    List<String> values = rows.get(r);
                    for (int c = 0; c < values.size(); c++) {
                        dataRow.createCell(c).setCellValue(values.get(c));
                    }
                }
            }
            workbook.write(out);
            bytes = out.toByteArray();
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"cp_tracker_sample.xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ))
                .body(bytes);
    }

    private List<String> filterSupportedPlatforms(List<String> requested) {
        if (requested == null) {
            return List.of();
        }
        List<String> filtered = new ArrayList<>();
        for (String platform : ExcelParserService.SUPPORTED_PLATFORMS) {
            if (requested.contains(platform)) {
                filtered.add(platform);
            }
        }
        return filtered;
    }
}
