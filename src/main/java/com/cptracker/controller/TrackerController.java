package com.cptracker.controller;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CodeChefContest;
import com.cptracker.model.CodeChefContestFetchRequest;
import com.cptracker.model.CodeforcesContest;
import com.cptracker.model.ContestFetchRequest;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.DateRangeFetchRequest;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.LeetCodeContest;
import com.cptracker.model.LeetCodeContestFetchRequest;
import com.cptracker.model.MultiContestFetchRequest;
import com.cptracker.model.ParseResult;
import com.cptracker.model.RankingRequest;
import com.cptracker.model.RankingTaskStatus;
import com.cptracker.service.ExcelParserService;
import com.cptracker.service.ExcelValidationException;
import com.cptracker.service.ExcelWriterService;
import com.cptracker.service.JobStorageService;
import com.cptracker.service.PlatformQueueService;
import com.cptracker.service.RankingService;
import com.cptracker.service.UploadRateLimiter;
import com.cptracker.service.client.CodeChefClient;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    private final CodeChefClient codeChefClient;
    private final PlatformQueueService platformQueueService;
    private final RankingService rankingService;
    private final TrackerProperties properties;

    public TrackerController(
            ExcelParserService excelParserService,
            ExcelWriterService excelWriterService,
            JobStorageService jobStorageService,
            UploadRateLimiter uploadRateLimiter,
            CodeforcesClient codeforcesClient,
            LeetCodeClient leetCodeClient,
            CodeChefClient codeChefClient,
            PlatformQueueService platformQueueService,
            RankingService rankingService,
            TrackerProperties properties
    ) {
        this.excelParserService = excelParserService;
        this.excelWriterService = excelWriterService;
        this.jobStorageService = jobStorageService;
        this.uploadRateLimiter = uploadRateLimiter;
        this.codeforcesClient = codeforcesClient;
        this.leetCodeClient = leetCodeClient;
        this.codeChefClient = codeChefClient;
        this.platformQueueService = platformQueueService;
        this.rankingService = rankingService;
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
     * Queues a background Codeforces single- or multi-contest fetch for an uploaded job.
     */
    @PostMapping("/jobs/{jobId}/codeforces/contest")
    public ResponseEntity<?> startCodeforcesContestFetch(
            @PathVariable String jobId,
            @RequestBody ContestFetchRequest body
    ) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid Codeforces contest."));
        }
        boolean hasList = body.contests() != null && !body.contests().isEmpty();
        if (!hasList && body.contestId() <= 0) {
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

        try {
            if (hasList) {
                FetchTaskStatus status = platformQueueService.enqueueMultiContest(
                        jobId, "Codeforces", body.contests(), cfParsed.students()
                );
                return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
            }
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
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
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
     * Queues a background LeetCode single- or multi-contest fetch for an uploaded job.
     */
    @PostMapping("/jobs/{jobId}/leetcode/contest")
    public ResponseEntity<?> startLeetCodeContestFetch(
            @PathVariable String jobId,
            @RequestBody LeetCodeContestFetchRequest body
    ) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid LeetCode contest."));
        }
        boolean hasList = body.contests() != null && !body.contests().isEmpty();
        if (!hasList && (body.contestTitle() == null || body.contestTitle().isBlank())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid LeetCode contest."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        jobStorageService.touchJob(jobId);
        ParseResult lcParsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                List.of("LeetCode")
        );

        try {
            if (hasList) {
                FetchTaskStatus status = platformQueueService.enqueueMultiContest(
                        jobId, "LeetCode", body.contests(), lcParsed.students()
                );
                return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
            }
            String contestDate = body.contestDate() != null ? body.contestDate().trim() : "";
            String contestTitle = body.contestTitle().trim();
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
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Lists CodeChef past contests starting on the requested IST date.
     */
    @GetMapping("/codechef/contests")
    public ResponseEntity<?> getCodeChefContests(@RequestParam("date") String dateStr) {
        LocalDate istDate;
        try {
            istDate = LocalDate.parse(dateStr.trim());
        } catch (DateTimeParseException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please choose a valid contest date (YYYY-MM-DD)."));
        }

        try {
            List<CodeChefContest> contests = codeChefClient.getContestsOnIstDate(istDate);
            return ResponseEntity.ok(Map.of("date", istDate.toString(), "contests", contests));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Queues a background CodeChef single- or multi-contest fetch for an uploaded job.
     */
    @PostMapping("/jobs/{jobId}/codechef/contest")
    public ResponseEntity<?> startCodeChefContestFetch(
            @PathVariable String jobId,
            @RequestBody CodeChefContestFetchRequest body
    ) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid CodeChef contest."));
        }
        boolean hasList = body.contests() != null && !body.contests().isEmpty();
        boolean hasCode = body.contestCode() != null && !body.contestCode().isBlank();
        boolean hasName = body.contestName() != null && !body.contestName().isBlank();
        if (!hasList && !hasCode && !hasName) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select a valid CodeChef contest."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        jobStorageService.touchJob(jobId);
        ParseResult ccParsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                List.of("CodeChef")
        );

        try {
            if (hasList) {
                FetchTaskStatus status = platformQueueService.enqueueMultiContest(
                        jobId, "CodeChef", body.contests(), ccParsed.students()
                );
                return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
            }
            String contestCode = hasCode ? body.contestCode().trim() : "";
            String contestName = hasName ? body.contestName().trim() : contestCode;
            String contestDate = body.contestDate() != null ? body.contestDate().trim() : "";

            FetchTaskStatus status = platformQueueService.enqueueCodeChefContest(
                    jobId,
                    contestDate,
                    contestCode,
                    contestName,
                    ccParsed.students()
            );
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Starts parallel multi-contest fetch tasks (one task per platform) in a single run.
     */
    @PostMapping("/jobs/{jobId}/contests")
    public ResponseEntity<?> startMultiPlatformContests(
            @PathVariable String jobId,
            @RequestBody MultiContestFetchRequest body
    ) {
        if (body == null || body.contests() == null || body.contests().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select at least one contest."));
        }

        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        Map<String, Map<String, ContestSelection>> grouped = new LinkedHashMap<>();
        int totalUnique = 0;
        for (ContestSelection item : body.contests()) {
            if (item == null || item.platform() == null || item.platform().isBlank()) {
                continue;
            }
            String canonical = ExcelParserService.SUPPORTED_PLATFORMS.stream()
                    .filter(p -> p.equalsIgnoreCase(item.platform().trim()))
                    .findFirst()
                    .orElse(null);
            if (canonical == null) {
                return ResponseEntity.badRequest().body(
                        Map.of("error", "Unsupported platform: " + item.platform())
                );
            }
            Map<String, ContestSelection> perPlatform = grouped.computeIfAbsent(canonical, ignored -> new LinkedHashMap<>());
            String key = item.contestKey();
            if (!perPlatform.containsKey(key)) {
                perPlatform.put(key, new ContestSelection(
                        canonical,
                        item.contestCode(),
                        item.contestTitle(),
                        item.contestDate(),
                        item.startTimeSeconds(),
                        item.endTimeSeconds(),
                        item.startIst(),
                        item.endIst()
                ));
                totalUnique++;
            }
        }

        if (grouped.isEmpty() || totalUnique == 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select at least one valid contest."));
        }

        for (Map.Entry<String, Map<String, ContestSelection>> entry : grouped.entrySet()) {
            if (entry.getValue().size() > PlatformQueueService.MAX_CONTESTS_PER_PLATFORM) {
                return ResponseEntity.badRequest().body(Map.of(
                        "error",
                        "Too many contests for " + entry.getKey()
                                + " (maximum " + PlatformQueueService.MAX_CONTESTS_PER_PLATFORM + " per platform)."
                ));
            }
        }
        if (totalUnique > PlatformQueueService.MAX_TOTAL_CONTESTS) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error",
                    "Too many contests selected (" + totalUnique
                            + "). Maximum is " + PlatformQueueService.MAX_TOTAL_CONTESTS + " contests in total."
            ));
        }

        jobStorageService.touchJob(jobId);
        List<String> requestedPlatforms = new ArrayList<>();
        for (String platform : ExcelParserService.SUPPORTED_PLATFORMS) {
            if (grouped.containsKey(platform) && !grouped.get(platform).isEmpty()) {
                requestedPlatforms.add(platform);
            }
        }
        Map<String, FetchTaskStatus> startedTasks = new LinkedHashMap<>();
        try {
            ParseResult parsed = excelParserService.parse(
                    jobId,
                    inputFile.getFileName().toString(),
                    inputFile,
                    requestedPlatforms
            );
            for (String platform : requestedPlatforms) {
                Map<String, ContestSelection> selections = grouped.get(platform);
                FetchTaskStatus task = platformQueueService.enqueueMultiContest(
                        jobId,
                        platform,
                        new ArrayList<>(selections.values()),
                        parsed.students()
                );
                startedTasks.put(platform, task);
            }
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("tasks", startedTasks));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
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
     * Reports contest headers in a completed task that already exist on the uploaded workbook sheet.
     */
    @GetMapping("/jobs/{jobId}/download/{taskId}/duplicates")
    public ResponseEntity<?> checkDownloadDuplicates(
            @PathVariable String jobId,
            @PathVariable String taskId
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
        List<ExcelWriterService.DuplicateHeaderInfo> duplicates =
                excelWriterService.findDuplicateContests(inputFile, targetPlatform, task);
        return ResponseEntity.ok(Map.of("duplicates", duplicates));
    }

    /**
     * Reports contest headers across multiple completed platform tasks that already exist in the workbook.
     */
    @GetMapping("/jobs/{jobId}/download-all/duplicates")
    public ResponseEntity<?> checkDownloadAllDuplicates(
            @PathVariable String jobId,
            @RequestParam("taskIds") List<String> taskIds
    ) throws IOException {
        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Upload session expired or already deleted. Please upload your .xlsx file again."));
        }
        List<ExcelWriterService.PlatformTaskPair> pairs = resolveCompletedTaskPairs(jobId, taskIds);
        if (pairs.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "No completed tasks found for download."));
        }
        List<ExcelWriterService.DuplicateHeaderInfo> duplicates =
                excelWriterService.findDuplicateContestsAcrossTasks(inputFile, pairs);
        return ResponseEntity.ok(Map.of("duplicates", duplicates));
    }

    /**
     * Writes completed results for multiple platforms into one workbook, streams it, and deletes temp files.
     */
    @GetMapping("/jobs/{jobId}/download-all")
    public ResponseEntity<?> downloadAllPlatformsExcel(
            @PathVariable String jobId,
            @RequestParam("taskIds") List<String> taskIds,
            @RequestParam(value = "duplicateAction", defaultValue = "skip") String duplicateAction,
            @RequestParam(value = "filename", required = false) String filename
    ) throws IOException {
        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Upload session expired or already deleted. Please upload your .xlsx file again."));
        }
        List<ExcelWriterService.PlatformTaskPair> pairs = resolveCompletedTaskPairs(jobId, taskIds);
        if (pairs.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Results are not ready yet. Please wait until fetching completes."));
        }

        String action = "overwrite".equalsIgnoreCase(duplicateAction) ? "overwrite" : "skip";
        ExcelWriterService.WriteOutcome outcome =
                excelWriterService.writeMultipleTasksWithReport(inputFile, pairs, action);

        platformQueueService.removeTasksForJob(jobId);
        rankingService.removeTasksForJob(jobId);
        jobStorageService.deleteJob(jobId);

        String downloadName = buildUpdatedFilename(filename, "_updated.xlsx");
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + downloadName + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ));
        if (!outcome.skippedContests().isEmpty()) {
            builder.header("X-Skipped-Contests", String.join(" | ", outcome.skippedContests()));
            builder.header("X-Skipped-Count", String.valueOf(outcome.skippedContests().size()));
        }
        return builder.body(outcome.bytes());
    }

    /**
     * Writes completed results to the first empty column(s), streams the updated .xlsx, and cleans up temp files.
     * For multi-platform runs, sibling platforms remain downloadable until the last platform is downloaded.
     */
    @GetMapping("/jobs/{jobId}/download/{taskId}")
    public ResponseEntity<?> downloadUpdatedExcel(
            @PathVariable String jobId,
            @PathVariable String taskId,
            @RequestParam(value = "duplicateAction", defaultValue = "skip") String duplicateAction,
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
        String action = "overwrite".equalsIgnoreCase(duplicateAction) ? "overwrite" : "skip";
        ExcelWriterService.WriteOutcome outcome =
                excelWriterService.writeResultsWithReport(inputFile, targetPlatform, task, action);

        boolean hasOthers = platformQueueService.hasOtherPlatformTasks(jobId, targetPlatform);
        platformQueueService.removeTasksForJobAndPlatform(jobId, targetPlatform);
        if (!hasOthers) {
            platformQueueService.removeTasksForJob(jobId);
            rankingService.removeTasksForJob(jobId);
            jobStorageService.deleteJob(jobId);
        }

        String downloadName = buildUpdatedFilename(filename, "_updated.xlsx");
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + downloadName + "\"")
                .header("X-Job-Deleted", hasOthers ? "false" : "true")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ));
        if (!outcome.skippedContests().isEmpty()) {
            builder.header("X-Skipped-Contests", String.join(" | ", outcome.skippedContests()));
            builder.header("X-Skipped-Count", String.valueOf(outcome.skippedContests().size()));
        }
        return builder.body(outcome.bytes());
    }

    private List<ExcelWriterService.PlatformTaskPair> resolveCompletedTaskPairs(String jobId, List<String> taskIds) {
        List<ExcelWriterService.PlatformTaskPair> pairs = new ArrayList<>();
        if (taskIds == null) {
            return pairs;
        }
        Set<String> seenPlatforms = new LinkedHashSet<>();
        for (String rawId : taskIds) {
            if (rawId == null || rawId.isBlank()) {
                continue;
            }
            FetchTaskStatus task = platformQueueService.getProgress(rawId.trim());
            if (task == null || !jobId.equals(task.jobId()) || !"COMPLETED".equals(task.status())) {
                continue;
            }
            String platform = task.platform() != null && !task.platform().isBlank() ? task.platform() : "Codeforces";
            if (seenPlatforms.add(platform)) {
                pairs.add(new ExcelWriterService.PlatformTaskPair(platform, task));
            }
        }
        return pairs;
    }

    private String buildUpdatedFilename(String rawFilename, String suffix) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return "cp_tracker" + suffix;
        }
        String base = Path.of(rawFilename).getFileName().toString()
                .replaceAll("(?i)\\.xlsx$", "")
                .replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isBlank()) {
            return "cp_tracker" + suffix;
        }
        return base + suffix;
    }

    /**
     * Queues a background per-platform and combined ranking task for an uploaded workbook.
     */
    @PostMapping("/jobs/{jobId}/ranking")
    public ResponseEntity<?> startRanking(
            @PathVariable String jobId,
            @RequestBody RankingRequest body
    ) {
        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }

        List<String> selectedPlatforms = filterSupportedPlatforms(body != null ? body.platforms() : null);
        if (selectedPlatforms.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please select at least one platform to rank."));
        }

        String metric = body != null && body.metric() != null ? body.metric().trim().toUpperCase() : "";
        if (!RankingService.METRIC_RATING.equals(metric)
                && !RankingService.METRIC_SOLVED_ALL_TIME.equals(metric)
                && !RankingService.METRIC_SOLVED_DATE_RANGE.equals(metric)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid ranking metric selected."));
        }

        LocalDate startDate = null;
        LocalDate endDate = null;
        if (RankingService.METRIC_SOLVED_DATE_RANGE.equals(metric)) {
            if (selectedPlatforms.size() != 1 || !"Codeforces".equals(selectedPlatforms.get(0))) {
                return ResponseEntity.badRequest().body(Map.of(
                        "error",
                        "Date Range solved ranking is only supported for Codeforces. Select only Codeforces or choose Rating / Problem Solved."
                ));
            }
            if (body.startDate() == null || body.startDate().isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Please choose a valid start date (YYYY-MM-DD)."));
            }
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
        }

        jobStorageService.touchJob(jobId);
        ParseResult parsed = excelParserService.parse(
                jobId,
                inputFile.getFileName().toString(),
                inputFile,
                selectedPlatforms
        );

        RankingTaskStatus status = rankingService.enqueueRankingTask(
                jobId, selectedPlatforms, metric, startDate, endDate, parsed.students()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
    }

    /**
     * Polls live ranking progress; exempt from the upload rate limiter.
     */
    @GetMapping("/ranking/progress/{taskId}")
    public ResponseEntity<?> getRankingProgress(@PathVariable String taskId) {
        RankingTaskStatus status = rankingService.getProgress(taskId);
        if (status == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Ranking task not found or expired."));
        }
        return ResponseEntity.ok(status);
    }

    /**
     * Exports the computed ranking tables as an .xlsx workbook and deletes the user's temporary folder.
     */
    @GetMapping("/jobs/{jobId}/ranking/download/{taskId}")
    public ResponseEntity<?> downloadRankingExcel(
            @PathVariable String jobId,
            @PathVariable String taskId,
            @RequestParam(value = "filename", required = false) String filename
    ) throws IOException {
        Path inputFile = jobStorageService.getInputFile(jobId);
        if (inputFile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Upload session expired or already deleted. Please upload your .xlsx file again."));
        }

        RankingTaskStatus task = rankingService.getProgress(taskId);
        if (task == null || !jobId.equals(task.jobId())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Ranking task not found or expired."));
        }
        if (!"COMPLETED".equals(task.status()) || task.ranking() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Rankings are not ready yet. Please wait until computation completes."));
        }

        byte[] rankingBytes = excelWriterService.buildRankingWorkbook(task.ranking());

        platformQueueService.removeTasksForJob(jobId);
        rankingService.removeTasksForJob(jobId);
        jobStorageService.deleteJob(jobId);

        String downloadName = buildUpdatedFilename(filename, "_ranking.xlsx");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + downloadName + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ))
                .body(rankingBytes);
    }

    /**
     * Re-runs only failed (Error) students for a completed fetch task, preserving already-succeeded cells.
     */
    @PostMapping("/jobs/{jobId}/retry/{taskId}")
    public ResponseEntity<?> retryFailedTask(
            @PathVariable String jobId,
            @PathVariable String taskId
    ) {
        if (jobStorageService.getInputFile(jobId) == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }
        jobStorageService.touchJob(jobId);
        try {
            FetchTaskStatus status = platformQueueService.enqueueRetryFailed(jobId, taskId);
            if (status == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                        Map.of("error", "Previous task not found or not yet completed.")
                );
            }
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Re-runs only failed (Error) platform lookups for a completed ranking task, preserving succeeded cells.
     */
    @PostMapping("/jobs/{jobId}/ranking/retry/{taskId}")
    public ResponseEntity<?> retryFailedRanking(
            @PathVariable String jobId,
            @PathVariable String taskId
    ) {
        if (jobStorageService.getInputFile(jobId) == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Upload session expired or not found. Please upload your .xlsx file again.")
            );
        }
        jobStorageService.touchJob(jobId);
        try {
            RankingTaskStatus status = rankingService.enqueueRetryFailed(jobId, taskId);
            if (status == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                        Map.of("error", "Previous ranking task not found or not yet completed.")
                );
            }
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(status);
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /**
     * Immediately deletes a user's isolated temporary folder and task state when they clear or reset.
     */
    @DeleteMapping("/jobs/{jobId}")
    public ResponseEntity<Map<String, String>> deleteJob(@PathVariable String jobId) {
        platformQueueService.removeTasksForJob(jobId);
        rankingService.removeTasksForJob(jobId);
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
