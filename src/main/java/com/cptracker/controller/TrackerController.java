package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CodeforcesContest;
import com.cptracker.model.ContestFetchRequest;
import com.cptracker.model.DateRangeFetchRequest;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.LeetCodeContest;
import com.cptracker.model.LeetCodeContestFetchRequest;
import com.cptracker.model.ParseResult;
import com.cptracker.service.ExcelParserService;
import com.cptracker.service.ExcelValidationException;
import com.cptracker.service.ExcelWriterService;
import com.cptracker.service.JobStorageService;
import com.cptracker.service.PlatformQueueService;
import com.cptracker.service.UploadRateLimiter;
import com.cptracker.service.client.CodeforcesClient;
import com.cptracker.service.client.LeetCodeClient;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * REST controller for Excel uploads, Codeforces contest lookup, background queue jobs, and progress polling.
 */
@RestController
@RequestMapping("/api")
public class TrackerController {

    private final ExcelParserService excelParserService;
    private final ExcelWriterService excelWriterService;
    private final JobStorageService jobStorageService;
    private final UploadRateLimiter uploadRateLimiter;
    private final CodeforcesClient codeforcesClient;
    private final LeetCodeClient leetCodeClient;
    private final PlatformQueueService platformQueueService;
    private final TrackerProperties properties;

    public TrackerController(
            ExcelParserService excelParserService,
            ExcelWriterService excelWriterService,
            JobStorageService jobStorageService,
            UploadRateLimiter uploadRateLimiter,
            CodeforcesClient codeforcesClient,
            LeetCodeClient leetCodeClient,
            PlatformQueueService platformQueueService,
            TrackerProperties properties
    ) {
        this.excelParserService = excelParserService;
        this.excelWriterService = excelWriterService;
        this.jobStorageService = jobStorageService;
        this.uploadRateLimiter = uploadRateLimiter;
        this.codeforcesClient = codeforcesClient;
        this.leetCodeClient = leetCodeClient;
        this.platformQueueService = platformQueueService;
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
     * Returns Codeforces contests starting on the requested IST date (YYYY-MM-DD).
     */
    @GetMapping("/codeforces/contests")
    public ResponseEntity<?> getCodeforcesContests(@RequestParam("date") String dateStr) {
        LocalDate istDate;
        try {
            istDate = LocalDate.parse(dateStr.trim());
        } catch (DateTimeParseException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please choose a valid contest date (YYYY-MM-DD)."));
        }

        try {
            List<CodeforcesContest> contests = codeforcesClient.getContestsOnIstDate(istDate);
            return ResponseEntity.ok(Map.of("date", istDate.toString(), "contests", contests));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Queues a background Codeforces contest fetch for an uploaded job and returns the task ID immediately.
     */
    @PostMapping("/jobs/{jobId}/codeforces/contest")
    public ResponseEntity<?> startCodeforcesContestFetch(
            @PathVariable String jobId,
            @RequestBody ContestFetchRequest body
    ) {
        if (body == null || body.contestId() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid Codeforces contest."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        jobStorageService.touchJob(jobId);
        ParseResult cfParsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                List.of("Codeforces")
        );

        String contestName = body.contestName() != null && !body.contestName().isBlank()
                ? body.contestName().trim()
                : "Contest #" + body.contestId();
        String contestDate = body.contestDate() != null ? body.contestDate().trim() : "";

        FetchTaskStatus status = platformQueueService.enqueueCodeforcesContest(
                jobId,
                contestDate,
                body.contestId(),
                contestName,
                cfParsed.students()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
    }

    /**
     * Queues a background Codeforces Particular Date or Date Range solved-count fetch in IST.
     */
    @PostMapping("/jobs/{jobId}/codeforces/date-range")
    public ResponseEntity<?> startCodeforcesDateRangeFetch(
            @PathVariable String jobId,
            @RequestBody DateRangeFetchRequest body
    ) {
        if (body == null || body.startDate() == null || body.startDate().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please choose a valid start date (YYYY-MM-DD)."));
        }

        LocalDate startDate;
        LocalDate endDate;
        try {
            startDate = LocalDate.parse(body.startDate().trim());
            endDate = (body.endDate() == null || body.endDate().isBlank())
                    ? startDate
                    : LocalDate.parse(body.endDate().trim());
        } catch (DateTimeParseException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please choose valid dates (YYYY-MM-DD)."));
        }

        if (endDate.isBefore(startDate)) {
            return ResponseEntity.badRequest().body(Map.of("error", "End date cannot be earlier than start date."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        jobStorageService.touchJob(jobId);
        ParseResult cfParsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                List.of("Codeforces")
        );

        FetchTaskStatus status = platformQueueService.enqueueCodeforcesDateRange(
                jobId,
                startDate,
                endDate,
                cfParsed.students()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
    }

    /**
     * Returns LeetCode contests starting on the requested IST date (YYYY-MM-DD).
     */
    @GetMapping("/leetcode/contests")
    public ResponseEntity<?> getLeetCodeContests(@RequestParam("date") String dateStr) {
        LocalDate istDate;
        try {
            istDate = LocalDate.parse(dateStr.trim());
        } catch (DateTimeParseException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please choose a valid contest date (YYYY-MM-DD)."));
        }

        try {
            List<LeetCodeContest> contests = leetCodeClient.getContestsOnIstDate(istDate);
            return ResponseEntity.ok(Map.of("date", istDate.toString(), "contests", contests));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Queues a background LeetCode contest fetch for an uploaded job and returns the task ID immediately.
     */
    @PostMapping("/jobs/{jobId}/leetcode/contest")
    public ResponseEntity<?> startLeetCodeContestFetch(
            @PathVariable String jobId,
            @RequestBody LeetCodeContestFetchRequest body
    ) {
        if (body == null || body.contestTitle() == null || body.contestTitle().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid LeetCode contest."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        String contestDate = body.contestDate() != null ? body.contestDate().trim() : "";
        String contestTitle = body.contestTitle().trim();

        jobStorageService.touchJob(jobId);
        ParseResult lcParsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                List.of("LeetCode")
        );

        String titleSlug = body.titleSlug() != null ? body.titleSlug().trim() : "";
        FetchTaskStatus status = platformQueueService.enqueueLeetCodeContest(
                jobId,
                contestDate,
                titleSlug,
                contestTitle,
                body.startTimeSeconds(),
                lcParsed.students()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
    }

    /**
     * Polls live task progress; exempt from the upload rate limiter.
     */
    @GetMapping("/progress/{taskId}")
    public ResponseEntity<?> getTaskProgress(@PathVariable String taskId) {
        FetchTaskStatus status = platformQueueService.getProgress(taskId);
        if (status == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Task not found or expired."));
        }
        return ResponseEntity.ok(status);
    }

    /**
     * Writes completed results to the first empty column(s), streams the updated .xlsx, and deletes temp files.
     */
    @GetMapping("/jobs/{jobId}/download/{taskId}")
    public ResponseEntity<?> downloadUpdatedExcel(
            @PathVariable String jobId,
            @PathVariable String taskId,
            @RequestParam(value = "filename", required = false) String filename
    ) throws IOException {
        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Upload session expired or already deleted. Please upload your .xlsx file again."));
        }

        FetchTaskStatus task = platformQueueService.getProgress(taskId);
        if (task == null || !jobId.equals(task.jobId())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Result task not found or expired."));
        }
        if (!"COMPLETED".equals(task.status())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Results are not ready yet. Please wait until fetching completes."));
        }

        String targetPlatform = task.platform() != null && !task.platform().isBlank()
                ? task.platform()
                : "Codeforces";
        byte[] updatedBytes = excelWriterService.writeResults(inputFile, targetPlatform, task);

        platformQueueService.removeTasksForJob(jobId);
        jobStorageService.deleteJob(jobId);

        String downloadName = buildUpdatedFilename(filename);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + downloadName + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ))
                .body(updatedBytes);
    }

    private String buildUpdatedFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return "cp_tracker_updated.xlsx";
        }
        String base = Path.of(rawFilename).getFileName().toString()
                .replaceAll("(?i)\\.xlsx$", "")
                .replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isBlank()) {
            return "cp_tracker_updated.xlsx";
        }
        return base + "_updated.xlsx";
    }

    /**
     * Immediately deletes a user's isolated temporary folder and task state when they clear or reset.
     */
    @DeleteMapping("/jobs/{jobId}")
    public ResponseEntity<Map<String, String>> deleteJob(@PathVariable String jobId) {
        platformQueueService.removeTasksForJob(jobId);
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
