package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.PlatformProgress;
import com.cptracker.model.RankingResult;
import com.cptracker.model.RankingRow;
import com.cptracker.model.RankingTaskStatus;
import com.cptracker.model.StudentPlatformStats;
import com.cptracker.model.UnifiedStudent;
import com.cptracker.service.client.CodeChefClient;
import com.cptracker.service.client.CodeforcesClient;
import com.cptracker.service.client.LeetCodeClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;

/**
 * Orchestrates parallel per-platform ranking fetches and computes per-platform and combined rankings.
 */
@Service
public class RankingService {

    public static final String METRIC_RATING = "RATING";
    public static final String METRIC_SOLVED_ALL_TIME = "SOLVED_ALL_TIME";
    public static final String METRIC_SOLVED_DATE_RANGE = "SOLVED_DATE_RANGE";

    private final CodeforcesClient codeforcesClient;
    private final LeetCodeClient leetCodeClient;
    private final CodeChefClient codeChefClient;
    private final PlatformQueueService platformQueueService;
    private final ExcelParserService excelParserService;
    private final JobStorageService jobStorageService;
    private final TrackerProperties properties;
    private final Map<String, RankingTaskState> tasks = new ConcurrentHashMap<>();

    public RankingService(
            CodeforcesClient codeforcesClient,
            LeetCodeClient leetCodeClient,
            CodeChefClient codeChefClient,
            PlatformQueueService platformQueueService,
            ExcelParserService excelParserService,
            JobStorageService jobStorageService,
            TrackerProperties properties
    ) {
        this.codeforcesClient = codeforcesClient;
        this.leetCodeClient = leetCodeClient;
        this.codeChefClient = codeChefClient;
        this.platformQueueService = platformQueueService;
        this.excelParserService = excelParserService;
        this.jobStorageService = jobStorageService;
        this.properties = properties;
    }

    /**
     * Queues one parallel worker per selected platform so slow or blocked platforms never delay others.
     */
    public RankingTaskStatus enqueueRankingTask(
            String jobId,
            List<String> platforms,
            String metric,
            LocalDate startDate,
            LocalDate endDate,
            List<UnifiedStudent> students
    ) {
        Map<String, List<UnifiedStudent>> studentsByPlatform = new LinkedHashMap<>();
        Map<String, Integer> totalsByPlatform = new LinkedHashMap<>();
        int totalFetches = 0;

        for (String platform : platforms) {
            List<UnifiedStudent> list = new ArrayList<>();
            for (UnifiedStudent s : students) {
                if (s.getUsernames().containsKey(platform)) {
                    list.add(s);
                }
            }
            studentsByPlatform.put(platform, list);
            totalsByPlatform.put(platform, list.size());
            totalFetches += list.size();
        }

        String taskId = UUID.randomUUID().toString().replace("-", "");
        String startStr = startDate != null ? startDate.toString() : "";
        String endStr = endDate != null ? endDate.toString() : "";

        RankingTaskState state = new RankingTaskState(
                taskId, jobId, metric, startStr, endStr, platforms, students,
                totalsByPlatform, totalFetches, new LinkedHashMap<>()
        );
        tasks.put(taskId, state);

        if (totalFetches == 0) {
            RankingResult emptyResult = computeRanking(platforms, metric, startStr, endStr, students, Map.of());
            state.finishImmediate(emptyResult);
            return state.snapshot();
        }

        state.markRunning();
        for (String platform : platforms) {
            List<UnifiedStudent> platStudents = studentsByPlatform.get(platform);
            Future<?> f = platformQueueService.submitPlatformTask(platform, () ->
                    runPlatformRankingWorker(state, platform, platStudents, startDate, endDate)
            );
            state.addFuture(f);
        }
        return state.snapshot();
    }

    /**
     * Re-runs only retryable (BLOCKED / TEMP_ERROR) lookups in parallel across platforms, leaving permanent errors and succeeded cells untouched.
     */
    public RankingTaskStatus enqueueRetryFailed(String jobId, String previousTaskId) {
        RankingTaskState prev = tasks.get(previousTaskId);
        if (prev == null || !jobId.equals(prev.jobId) || !"COMPLETED".equals(prev.status)) {
            return null;
        }

        Map<String, Map<String, StudentPlatformStats>> baseStats = prev.copyStatsByPlatform();
        Map<String, List<UnifiedStudent>> retryByPlatform = new LinkedHashMap<>();
        Map<String, Integer> totalsByPlatform = new LinkedHashMap<>();
        int totalRetries = 0;

        for (String platform : prev.platforms) {
            Map<String, StudentPlatformStats> platformStats = baseStats.getOrDefault(platform, Map.of());
            List<UnifiedStudent> retryStudents = new ArrayList<>();
            for (UnifiedStudent student : prev.students) {
                if (!student.getUsernames().containsKey(platform)) {
                    continue;
                }
                String regKey = excelParserService.normalizeKey(student.getRegisterNumber());
                StudentPlatformStats existing = platformStats.get(regKey);
                if (existing == null || isRetryableStat(existing)) {
                    retryStudents.add(student);
                }
            }
            if (!retryStudents.isEmpty()) {
                retryByPlatform.put(platform, retryStudents);
                totalsByPlatform.put(platform, retryStudents.size());
                totalRetries += retryStudents.size();
            }
        }

        if (totalRetries == 0) {
            throw new IllegalStateException("No retryable failures (blocked or temporary errors) to retry.");
        }

        String retryTaskId = UUID.randomUUID().toString().replace("-", "");
        List<String> activePlatforms = List.copyOf(retryByPlatform.keySet());
        RankingTaskState retryState = new RankingTaskState(
                retryTaskId, jobId, prev.metric, prev.startDate, prev.endDate,
                prev.platforms, prev.students, totalsByPlatform, totalRetries, baseStats
        );
        retryState.setPendingPlatforms(activePlatforms.size());
        tasks.put(retryTaskId, retryState);

        LocalDate start = prev.startDate != null && !prev.startDate.isBlank() ? LocalDate.parse(prev.startDate) : null;
        LocalDate end = prev.endDate != null && !prev.endDate.isBlank() ? LocalDate.parse(prev.endDate) : null;

        retryState.markRunning();
        for (String platform : activePlatforms) {
            List<UnifiedStudent> platStudents = retryByPlatform.get(platform);
            Future<?> f = platformQueueService.submitPlatformTask(platform, () ->
                    runPlatformRankingWorker(retryState, platform, platStudents, start, end)
            );
            retryState.addFuture(f);
        }

        return retryState.snapshot();
    }

    /**
     * Returns live progress (including per-platform progress) and computed ranking result once complete.
     */
    public RankingTaskStatus getProgress(String taskId) {
        RankingTaskState state = tasks.get(taskId);
        return state != null ? state.snapshot() : null;
    }

    /**
     * Removes ranking task snapshots belonging to a deleted upload job.
     */
    public void removeTasksForJob(String jobId) {
        tasks.entrySet().removeIf(entry -> {
            RankingTaskState state = entry.getValue();
            if (state.jobId.equals(jobId)) {
                state.cancel();
                return true;
            }
            return false;
        });
    }

    /**
     * Cleans up expired ranking task snapshots beyond the configured TTL.
     */
    @Scheduled(fixedDelay = 300_000)
    public void cleanupExpiredTasks() {
        Instant cutoff = Instant.now().minus(properties.getJobTtlMinutes(), ChronoUnit.MINUTES);
        tasks.entrySet().removeIf(entry -> {
            RankingTaskState state = entry.getValue();
            return state.isTerminal() && state.updatedAt.isBefore(cutoff);
        });
    }

    /**
     * Pure ranking calculation: computes per-platform and Combined rankings matched by Register Number.
     */
    public RankingResult computeRanking(
            List<String> platforms,
            String metric,
            String startDate,
            String endDate,
            List<UnifiedStudent> students,
            Map<String, Map<String, StudentPlatformStats>> statsByPlatform
    ) {
        boolean isRating = METRIC_RATING.equals(metric);
        Map<String, Double> maxRatingByPlatform = isRating
                ? computeMaxRatings(platforms, statsByPlatform)
                : Map.of();

        Map<String, Integer> failedCountByPlatform = new LinkedHashMap<>();
        Map<String, Integer> retryableCountByPlatform = new LinkedHashMap<>();
        int totalRetryableCount = 0;

        for (String platform : platforms) {
            int failed = 0;
            int retryable = 0;
            Map<String, StudentPlatformStats> pStats = statsByPlatform.getOrDefault(platform, Map.of());
            for (UnifiedStudent student : students) {
                if (!student.getUsernames().containsKey(platform)) {
                    continue;
                }
                StudentPlatformStats stat = pStats.get(excelParserService.normalizeKey(student.getRegisterNumber()));
                CellStatus status = resolveCellStatus(stat, isRating);
                if (status.isFailure()) {
                    failed++;
                    if (status.isRetryable()) {
                        retryable++;
                    }
                }
            }
            failedCountByPlatform.put(platform, failed);
            retryableCountByPlatform.put(platform, retryable);
            totalRetryableCount += retryable;
        }

        Map<String, List<RankingRow>> platformRows = new LinkedHashMap<>();
        for (String platform : platforms) {
            List<RankingRow> rows = buildPlatformRows(
                    platform, isRating, maxRatingByPlatform.getOrDefault(platform, 0.0), students,
                    statsByPlatform.getOrDefault(platform, Map.of())
            );
            platformRows.put(platform, assignRanks(rows));
        }

        List<RankingRow> combinedRaw = new ArrayList<>(students.size());
        for (UnifiedStudent student : students) {
            combinedRaw.add(buildCombinedRow(student, platforms, isRating, maxRatingByPlatform, statsByPlatform));
        }

        boolean partial = totalRetryableCount > 0;
        String warningMessage = buildWarningMessage(platforms, failedCountByPlatform, retryableCountByPlatform);

        String metricLabel = switch (metric) {
            case METRIC_RATING -> "Rating (Scaled to 100 & Averaged)";
            case METRIC_SOLVED_DATE_RANGE -> startDate != null && startDate.equals(endDate)
                    ? "Problem Solved (" + startDate + " IST)"
                    : "Problem Solved (" + startDate + " to " + endDate + " IST)";
            default -> "Problem Solved";
        };

        return new RankingResult(
                metric,
                metricLabel,
                startDate != null ? startDate : "",
                endDate != null ? endDate : "",
                List.copyOf(platforms),
                maxRatingByPlatform,
                partial,
                warningMessage,
                failedCountByPlatform,
                retryableCountByPlatform,
                totalRetryableCount,
                assignRanks(combinedRaw),
                platformRows
        );
    }

    private void runPlatformRankingWorker(
            RankingTaskState state,
            String platform,
            List<UnifiedStudent> platStudents,
            LocalDate startDate,
            LocalDate endDate
    ) {
        state.markPlatformRunning(platform);
        try {
            Map<String, StudentPlatformStats> fetchedForPlatform = new LinkedHashMap<>();
            CodeChefClient.RunSession ccSession = "CodeChef".equals(platform)
                    ? codeChefClient.newRunSession()
                    : null;
            if (ccSession != null) {
                state.setPlatformCodeChefSession(platform, ccSession);
            }

            for (UnifiedStudent student : platStudents) {
                if (state.cancelled || Thread.currentThread().isInterrupted()) {
                    state.markPlatformFailed(platform, "Task was cancelled.");
                    return;
                }
                if (jobStorageService.getJobDir(state.jobId) == null) {
                    state.markPlatformFailed(platform, "Upload session was cleared or expired.");
                    return;
                }

                jobStorageService.touchJob(state.jobId);
                String handle = student.getUsernames().getOrDefault(platform, "");
                state.setPlatformCurrentStudent(platform, student.getDisplayName() + (handle.isEmpty() ? "" : " (" + handle + ")"));

                StudentPlatformStats stat;
                if (ccSession != null && ccSession.isCircuitTripped()) {
                    stat = StudentPlatformStats.error(
                            student.getRegisterNumber(), student.getDisplayName(), "CodeChef", handle,
                            CellStatus.BLOCKED, "CodeChef paused — use Retry failed only",
                            CodeChefClient.CIRCUIT_BREAKER_REASON
                    );
                } else {
                    stat = fetchOneStudentStat(
                            platform, state.metric, startDate, endDate, student, handle, ccSession
                    );
                    if (ccSession != null) {
                        CellStatus rawStatus = resolveCellStatus(stat, METRIC_RATING.equals(state.metric));
                        ccSession.recordStudentOutcome(rawStatus == CellStatus.BLOCKED);
                    }
                }
                String regKey = excelParserService.normalizeKey(student.getRegisterNumber());
                fetchedForPlatform.put(regKey, stat);

                CellStatus status = resolveCellStatus(stat, METRIC_RATING.equals(state.metric));
                state.recordPlatformStudent(platform, status);
            }

            if (ccSession != null) {
                ccSession.logSummary("ranking", platStudents.size());
            }

            state.markPlatformCompleted(platform, fetchedForPlatform, this);
        } catch (Exception ex) {
            state.markPlatformFailed(platform, "Unexpected error while fetching " + platform + " stats.");
        }
    }

    private StudentPlatformStats fetchOneStudentStat(
            String platform,
            String metric,
            LocalDate startDate,
            LocalDate endDate,
            UnifiedStudent student,
            String handle,
            CodeChefClient.RunSession ccSession
    ) {
        String regNo = student.getRegisterNumber();
        String name = student.getDisplayName();

        if ("Codeforces".equals(platform)) {
            if (METRIC_SOLVED_DATE_RANGE.equals(metric)) {
                ContestStudentResult rangeResult = codeforcesClient.fetchSolvedInIstRange(
                        startDate, endDate, regNo, name, handle
                );
                if (rangeResult.statusType() != null && rangeResult.statusType().isFailure()) {
                    return StudentPlatformStats.error(
                            regNo, name, "Codeforces", handle,
                            rangeResult.statusType(), rangeResult.hint(), rangeResult.note()
                    );
                }
                int solved = Integer.parseInt(rangeResult.problemsSolved());
                return new StudentPlatformStats(regNo, name, "Codeforces", handle, null, solved, false, false, rangeResult.note());
            }
            boolean includeSolved = METRIC_SOLVED_ALL_TIME.equals(metric);
            return codeforcesClient.fetchProfileStats(regNo, name, handle, includeSolved);
        }

        if ("LeetCode".equals(platform)) {
            return leetCodeClient.fetchProfileStats(regNo, name, handle);
        }

        boolean requireSolvedCount = !METRIC_RATING.equals(metric);
        return codeChefClient.fetchProfileStats(regNo, name, handle, requireSolvedCount, ccSession);
    }

    private boolean isRetryableStat(StudentPlatformStats stat) {
        return stat.error() && stat.statusType() != null && stat.statusType().isRetryable();
    }

    private CellStatus resolveCellStatus(StudentPlatformStats stat, boolean isRating) {
        if (stat == null) {
            return CellStatus.TEMP_ERROR;
        }
        if (stat.error()) {
            return stat.statusType() != null ? stat.statusType() : CellStatus.TEMP_ERROR;
        }
        if (!isRating && stat.totalSolved() == null) {
            return CellStatus.INCOMPLETE;
        }
        return CellStatus.SUCCESS;
    }

    private String displayForFailureStatus(CellStatus status) {
        return switch (status) {
            case BLOCKED, TEMP_ERROR -> "Partial";
            case INVALID_USER -> "Check username";
            case INCOMPLETE -> "Incomplete";
            case SUCCESS -> "";
        };
    }

    private String defaultHintForStatus(CellStatus status, StudentPlatformStats stat) {
        if (stat != null && stat.hint() != null && !stat.hint().isBlank()) {
            return stat.hint();
        }
        return switch (status) {
            case INVALID_USER -> "Check username in Excel";
            case BLOCKED -> "Blocked / rate limit — use Retry failed only";
            case TEMP_ERROR -> "Temporary failure — use Retry failed only";
            case INCOMPLETE -> "Incomplete data";
            case SUCCESS -> "";
        };
    }

    private String buildWarningMessage(
            List<String> platforms,
            Map<String, Integer> failedCountByPlatform,
            Map<String, Integer> retryableCountByPlatform
    ) {
        List<String> parts = new ArrayList<>();
        int totalFailed = 0;
        int totalRetryable = 0;

        for (String p : platforms) {
            int f = failedCountByPlatform.getOrDefault(p, 0);
            int r = retryableCountByPlatform.getOrDefault(p, 0);
            if (f > 0) {
                totalFailed += f;
                totalRetryable += r;
                parts.add(p + ": " + f + " failed" + (r > 0 ? " (" + r + " retryable)" : ""));
            }
        }
        if (totalFailed == 0) {
            return "";
        }
        if (totalRetryable > 0) {
            return "Partial ranking (" + String.join(", ", parts)
                    + "). Students with failures are shown as Incomplete (never 0). Use Retry failed only to re-run blocked/temporary failures.";
        }
        return "Ranking completed with permanent cell issues (" + String.join(", ", parts)
                + "). Check invalid usernames in Excel; affected students are marked Incomplete (never 0).";
    }

    private Map<String, Double> computeMaxRatings(
            List<String> platforms,
            Map<String, Map<String, StudentPlatformStats>> statsByPlatform
    ) {
        Map<String, Double> maxByPlatform = new LinkedHashMap<>();
        for (String platform : platforms) {
            double max = 0.0;
            Map<String, StudentPlatformStats> stats = statsByPlatform.getOrDefault(platform, Map.of());
            for (StudentPlatformStats stat : stats.values()) {
                if (!stat.error() && stat.hasRating() && stat.rating() != null && stat.rating() > max) {
                    max = stat.rating();
                }
            }
            maxByPlatform.put(platform, round2(max));
        }
        return maxByPlatform;
    }

    private List<RankingRow> buildPlatformRows(
            String platform,
            boolean isRating,
            double maxRating,
            List<UnifiedStudent> students,
            Map<String, StudentPlatformStats> stats
    ) {
        List<RankingRow> rows = new ArrayList<>();
        for (UnifiedStudent student : students) {
            if (!student.getUsernames().containsKey(platform)) {
                continue;
            }

            String regKey = excelParserService.normalizeKey(student.getRegisterNumber());
            String handle = student.getUsernames().getOrDefault(platform, "");
            StudentPlatformStats stat = stats.get(regKey);
            CellStatus cellStatus = resolveCellStatus(stat, isRating);

            Map<String, String> handles = Map.of(platform, handle);
            Map<String, String> rawMap = new LinkedHashMap<>();
            Map<String, CellStatus> statusMap = new LinkedHashMap<>();
            Map<String, String> hintMap = new LinkedHashMap<>();
            Map<String, Double> scaledMap = new LinkedHashMap<>();

            statusMap.put(platform, cellStatus);

            if (cellStatus.isFailure()) {
                String label = displayForFailureStatus(cellStatus);
                String hint = defaultHintForStatus(cellStatus, stat);
                rawMap.put(platform, label);
                hintMap.put(platform, hint);
                String note = stat != null && stat.note() != null && !stat.note().isBlank()
                        ? stat.note() + " (" + hint + ")"
                        : hint;
                rows.add(new RankingRow(
                        0, "Incomplete", student.getRegisterNumber(), student.getDisplayName(),
                        handles, rawMap, statusMap, hintMap, scaledMap, null, label, true, note
                ));
                continue;
            }

            hintMap.put(platform, "");
            if (isRating) {
                if (!stat.hasRating() || stat.rating() == null || stat.rating() <= 0) {
                    rawMap.put(platform, "No rating");
                    scaledMap.put(platform, 0.0);
                    rows.add(new RankingRow(
                            0, "", student.getRegisterNumber(), student.getDisplayName(),
                            handles, rawMap, statusMap, hintMap, scaledMap, 0.0, "No rating", false, stat.note()
                    ));
                } else {
                    String formatted = formatRating(stat.rating());
                    double scaled = maxRating > 0.0 ? round2((stat.rating() / maxRating) * 100.0) : 0.0;
                    rawMap.put(platform, formatted);
                    scaledMap.put(platform, scaled);
                    rows.add(new RankingRow(
                            0, "", student.getRegisterNumber(), student.getDisplayName(),
                            handles, rawMap, statusMap, hintMap, scaledMap, stat.rating(), formatted, false, "OK"
                    ));
                }
            } else {
                String solvedStr = String.valueOf(stat.totalSolved());
                rawMap.put(platform, solvedStr);
                rows.add(new RankingRow(
                        0, "", student.getRegisterNumber(), student.getDisplayName(),
                        handles, rawMap, statusMap, hintMap, scaledMap, stat.totalSolved().doubleValue(), solvedStr, false, stat.note()
                ));
            }
        }
        return rows;
    }

    private RankingRow buildCombinedRow(
            UnifiedStudent student,
            List<String> platforms,
            boolean isRating,
            Map<String, Double> maxRatingByPlatform,
            Map<String, Map<String, StudentPlatformStats>> statsByPlatform
    ) {
        String regKey = excelParserService.normalizeKey(student.getRegisterNumber());
        Map<String, String> handles = new LinkedHashMap<>();
        Map<String, String> rawMap = new LinkedHashMap<>();
        Map<String, CellStatus> statusMap = new LinkedHashMap<>();
        Map<String, String> hintMap = new LinkedHashMap<>();
        Map<String, Double> scaledMap = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();

        boolean anyError = false;
        double sumScaled = 0.0;
        int sumSolved = 0;

        for (String platform : platforms) {
            if (!student.getUsernames().containsKey(platform)) {
                handles.put(platform, "");
                rawMap.put(platform, isRating ? "No rating (0)" : "Not in sheet (0)");
                statusMap.put(platform, CellStatus.SUCCESS);
                hintMap.put(platform, "Not in " + platform + " sheet");
                if (isRating) {
                    scaledMap.put(platform, 0.0);
                }
                notes.add("Missing on " + platform + " (counted as 0)");
                continue;
            }

            String handle = student.getUsernames().getOrDefault(platform, "");
            handles.put(platform, handle);
            StudentPlatformStats stat = statsByPlatform.getOrDefault(platform, Map.of()).get(regKey);
            CellStatus cellStatus = resolveCellStatus(stat, isRating);
            statusMap.put(platform, cellStatus);

            if (cellStatus.isFailure()) {
                anyError = true;
                String cellDisplay = displayForFailureStatus(cellStatus);
                String hint = defaultHintForStatus(cellStatus, stat);
                rawMap.put(platform, cellDisplay);
                hintMap.put(platform, hint);
                notes.add(platform + ": " + hint);
                continue;
            }

            hintMap.put(platform, "");
            if (isRating) {
                if (!stat.hasRating() || stat.rating() == null || stat.rating() <= 0) {
                    rawMap.put(platform, "No rating");
                    scaledMap.put(platform, 0.0);
                } else {
                    double maxRating = maxRatingByPlatform.getOrDefault(platform, 0.0);
                    double scaled = maxRating > 0.0 ? (stat.rating() / maxRating) * 100.0 : 0.0;
                    sumScaled += scaled;
                    rawMap.put(platform, formatRating(stat.rating()));
                    scaledMap.put(platform, round2(scaled));
                }
            } else {
                sumSolved += stat.totalSolved();
                rawMap.put(platform, String.valueOf(stat.totalSolved()));
            }
        }

        if (anyError) {
            return new RankingRow(
                    0, "Incomplete", student.getRegisterNumber(), student.getDisplayName(),
                    handles, rawMap, statusMap, hintMap, scaledMap, null, "Incomplete", true, String.join("; ", notes)
            );
        }

        if (isRating) {
            double avg = round2(sumScaled / platforms.size());
            return new RankingRow(
                    0, "", student.getRegisterNumber(), student.getDisplayName(),
                    handles, rawMap, statusMap, hintMap, scaledMap, avg, formatDecimal2(avg), false,
                    notes.isEmpty() ? "OK" : String.join("; ", notes)
            );
        }

        return new RankingRow(
                0, "", student.getRegisterNumber(), student.getDisplayName(),
                handles, rawMap, statusMap, hintMap, scaledMap, (double) sumSolved, String.valueOf(sumSolved), false,
                notes.isEmpty() ? "OK" : String.join("; ", notes)
        );
    }

    private List<RankingRow> assignRanks(List<RankingRow> rows) {
        List<RankingRow> sorted = new ArrayList<>(rows);
        sorted.sort(
                Comparator.comparing(RankingRow::hasError)
                        .thenComparing((a, b) -> {
                            if (a.hasError() && b.hasError()) {
                                return 0;
                            }
                            return Double.compare(b.scoreValue(), a.scoreValue());
                        })
                        .thenComparing(RankingRow::registerNumber, String.CASE_INSENSITIVE_ORDER)
        );

        List<RankingRow> ranked = new ArrayList<>(sorted.size());
        int currentRank = 0;
        Double previousScore = null;

        for (int i = 0; i < sorted.size(); i++) {
            RankingRow row = sorted.get(i);
            if (row.hasError()) {
                ranked.add(new RankingRow(
                        0, "Incomplete", row.registerNumber(), row.studentName(),
                        row.handles(), row.rawDisplayByPlatform(), row.cellStatusByPlatform(),
                        row.hintByPlatform(), row.scaledByPlatform(),
                        null, row.scoreDisplay(), true, row.notes()
                ));
                continue;
            }

            if (previousScore == null || Math.abs(row.scoreValue() - previousScore) > 1e-6) {
                currentRank = i + 1;
                previousScore = row.scoreValue();
            }
            ranked.add(new RankingRow(
                    currentRank, String.valueOf(currentRank), row.registerNumber(), row.studentName(),
                    row.handles(), row.rawDisplayByPlatform(), row.cellStatusByPlatform(),
                    row.hintByPlatform(), row.scaledByPlatform(),
                    row.scoreValue(), row.scoreDisplay(), false, row.notes()
            ));
        }

        return ranked;
    }

    private String formatRating(double rating) {
        if (Math.abs(rating - Math.rint(rating)) < 0.05) {
            return String.valueOf(Math.round(rating));
        }
        return formatDecimal2(rating);
    }

    private String formatDecimal2(double value) {
        return String.format(Locale.ENGLISH, "%.2f", value);
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static final class PlatformTracker {
        private final String platform;
        private final int total;
        private String status = "QUEUED";
        private int completed = 0;
        private int blockedCount = 0;
        private int errorCount = 0;
        private int retryableCount = 0;
        private String currentStudent = "Waiting in queue...";
        private String errorMessage = "";
        private CodeChefClient.RunSession codeChefSession = null;

        private PlatformTracker(String platform, int total) {
            this.platform = platform;
            this.total = total;
        }

        private PlatformProgress snapshot() {
            int done = Math.max(0, completed - blockedCount);
            int remaining = Math.max(0, total - completed);
            Integer etaSeconds = (codeChefSession != null && "RUNNING".equals(status))
                    ? codeChefSession.estimateEtaSeconds(remaining)
                    : null;
            return new PlatformProgress(
                    platform, status, done, blockedCount, errorCount, retryableCount,
                    total, remaining, currentStudent, errorMessage, etaSeconds
            );
        }
    }

    private static final class RankingTaskState {
        private final String taskId;
        private final String jobId;
        private final String metric;
        private final String startDate;
        private final String endDate;
        private final List<String> platforms;
        private final List<UnifiedStudent> students;
        private final int total;

        private String status = "QUEUED";
        private int completed = 0;
        private int blockedCount = 0;
        private int retryableCount = 0;
        private int pendingPlatforms;
        private final Map<String, PlatformTracker> platformTrackers = new LinkedHashMap<>();
        private final Map<String, Map<String, StudentPlatformStats>> statsByPlatform = new LinkedHashMap<>();
        private RankingResult ranking;
        private String errorMessage = "";
        private volatile boolean cancelled = false;
        private final List<Future<?>> futures = new CopyOnWriteArrayList<>();
        private Instant updatedAt = Instant.now();

        private void addFuture(Future<?> future) {
            if (future == null) {
                return;
            }
            futures.add(future);
            if (cancelled) {
                future.cancel(true);
            }
        }

        private void cancel() {
            this.cancelled = true;
            for (Future<?> f : futures) {
                f.cancel(true);
            }
        }

        private RankingTaskState(
                String taskId,
                String jobId,
                String metric,
                String startDate,
                String endDate,
                List<String> platforms,
                List<UnifiedStudent> students,
                Map<String, Integer> totalsByPlatform,
                int total,
                Map<String, Map<String, StudentPlatformStats>> initialStats
        ) {
            this.taskId = taskId;
            this.jobId = jobId;
            this.metric = metric;
            this.startDate = startDate;
            this.endDate = endDate;
            this.platforms = List.copyOf(platforms);
            this.students = List.copyOf(students);
            this.total = total;
            this.pendingPlatforms = totalsByPlatform.size();

            for (Map.Entry<String, Integer> entry : totalsByPlatform.entrySet()) {
                this.platformTrackers.put(entry.getKey(), new PlatformTracker(entry.getKey(), entry.getValue()));
            }
            for (Map.Entry<String, Map<String, StudentPlatformStats>> entry : initialStats.entrySet()) {
                this.statsByPlatform.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
            }
        }

        synchronized void setPendingPlatforms(int count) {
            this.pendingPlatforms = count;
        }

        synchronized void markRunning() {
            this.status = "RUNNING";
            this.updatedAt = Instant.now();
        }

        synchronized void setPlatformCodeChefSession(String platform, CodeChefClient.RunSession session) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.codeChefSession = session;
            }
        }

        synchronized void markPlatformRunning(String platform) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.status = "RUNNING";
            }
            this.updatedAt = Instant.now();
        }

        synchronized void setPlatformCurrentStudent(String platform, String currentStudent) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.currentStudent = currentStudent;
            }
            this.updatedAt = Instant.now();
        }

        synchronized void recordPlatformStudent(String platform, CellStatus cellStatus) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.completed++;
                if (cellStatus == CellStatus.BLOCKED) {
                    tracker.blockedCount++;
                    this.blockedCount++;
                }
                if (cellStatus.isFailure()) {
                    tracker.errorCount++;
                }
                if (cellStatus.isRetryable()) {
                    tracker.retryableCount++;
                }
            }
            this.completed++;
            this.updatedAt = Instant.now();
        }

        synchronized void markPlatformCompleted(
                String platform,
                Map<String, StudentPlatformStats> fetched,
                RankingService rankingService
        ) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.status = "COMPLETED";
                tracker.currentStudent = "Done";
            }
            statsByPlatform.computeIfAbsent(platform, k -> new LinkedHashMap<>()).putAll(fetched);
            pendingPlatforms--;
            if (pendingPlatforms <= 0) {
                RankingResult result = rankingService.computeRanking(
                        platforms, metric, startDate, endDate, students, copyStatsByPlatform()
                );
                this.ranking = result;
                this.retryableCount = result.totalRetryableCount();
                this.status = "COMPLETED";
            }
            this.updatedAt = Instant.now();
        }

        synchronized void markPlatformFailed(String platform, String message) {
            PlatformTracker tracker = platformTrackers.get(platform);
            if (tracker != null) {
                tracker.status = "FAILED";
                tracker.errorMessage = message;
            }
            this.status = "FAILED";
            this.errorMessage = message;
            this.updatedAt = Instant.now();
        }

        synchronized void finishImmediate(RankingResult result) {
            this.ranking = result;
            this.retryableCount = result.totalRetryableCount();
            this.status = "COMPLETED";
            this.updatedAt = Instant.now();
        }

        synchronized Map<String, Map<String, StudentPlatformStats>> copyStatsByPlatform() {
            Map<String, Map<String, StudentPlatformStats>> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, StudentPlatformStats>> entry : statsByPlatform.entrySet()) {
                copy.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
            }
            return copy;
        }

        synchronized boolean isTerminal() {
            return "COMPLETED".equals(status) || "FAILED".equals(status);
        }

        synchronized RankingTaskStatus snapshot() {
            Map<String, PlatformProgress> prog = new LinkedHashMap<>();
            List<String> activeSteps = new ArrayList<>();
            for (Map.Entry<String, PlatformTracker> entry : platformTrackers.entrySet()) {
                PlatformProgress snap = entry.getValue().snapshot();
                prog.put(entry.getKey(), snap);
                if ("RUNNING".equals(snap.status())) {
                    activeSteps.add(entry.getKey() + ": " + snap.currentStudent());
                }
            }
            String stepSummary = activeSteps.isEmpty()
                    ? ("COMPLETED".equals(status) ? "Completed" : "Waiting in queue...")
                    : String.join(" | ", activeSteps);

            return new RankingTaskStatus(
                    taskId, jobId, status, completed, blockedCount, retryableCount, total,
                    stepSummary, metric, startDate, endDate, platforms, prog, ranking, errorMessage
            );
        }
    }
}
