package com.cptracker.service.client;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.CodeforcesContest;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.StudentPlatformStats;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Fetches contest lists and live contest submissions from the public Codeforces API using IST dates.
 */
@Service
public class CodeforcesClient {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter IST_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm a 'IST'", Locale.ENGLISH);
    private static final Pattern VALID_HANDLE = Pattern.compile("^[A-Za-z0-9_.-]+$");
    private static final Set<String> LIVE_PARTICIPANT_TYPES = Set.of("CONTESTANT", "OUT_OF_COMPETITION");
    private static final int USER_STATUS_PAGE_SIZE = 1000;
    private static final int MAX_USER_STATUS_PAGES = 10;
    private static final int MAX_RETRIES = 2;

    private final TrackerProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final Object requestSerialLock = new Object();
    private final Object rateLock = new Object();
    private long lastRequestEpochMs = 0L;

    private final Object cacheLock = new Object();
    private List<CodeforcesContest> cachedContests = List.of();
    private Instant contestsCachedAt = Instant.EPOCH;

    public CodeforcesClient(TrackerProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Returns all non-upcoming Codeforces contests whose start time falls on the given IST date.
     */
    public List<CodeforcesContest> getContestsOnIstDate(LocalDate istDate) {
        List<CodeforcesContest> allContests = loadContestList();
        List<CodeforcesContest> matching = new ArrayList<>();

        for (CodeforcesContest contest : allContests) {
            if ("BEFORE".equalsIgnoreCase(contest.phase()) || contest.startTimeSeconds() <= 0) {
                continue;
            }
            LocalDate contestDate = Instant.ofEpochSecond(contest.startTimeSeconds())
                    .atZone(IST)
                    .toLocalDate();
            if (istDate.equals(contestDate)) {
                matching.add(contest);
            }
        }

        matching.sort(Comparator.comparingLong(CodeforcesContest::startTimeSeconds));
        return matching;
    }

    /**
     * Fetches one student's Codeforces submissions once and evaluates every selected contest from them.
     */
    public Map<String, ContestStudentResult> fetchContestsForStudent(
            List<ContestSelection> contests,
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        Map<String, ContestStudentResult> out = new LinkedHashMap<>();
        if (contests == null || contests.isEmpty()) {
            return out;
        }

        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, "",
                        CellStatus.INVALID_USER, "Check username in Excel", "Missing Codeforces handle"
                ));
            }
            return out;
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.INVALID_USER, "Check username in Excel", "Invalid Codeforces handle format"
                ));
            }
            return out;
        }

        Set<Long> targetContestIds = new HashSet<>();
        long minStartEpoch = Long.MAX_VALUE;
        for (ContestSelection c : contests) {
            long cid = parseContestId(c.contestCode());
            if (cid > 0) {
                targetContestIds.add(cid);
            }
            if (c.startTimeSeconds() > 0) {
                minStartEpoch = Math.min(minStartEpoch, c.startTimeSeconds());
            } else {
                minStartEpoch = 0L;
            }
        }
        if (minStartEpoch == Long.MAX_VALUE) {
            minStartEpoch = 0L;
        }

        try {
            String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);
            Set<Long> attendedLiveIds = new HashSet<>();
            Map<Long, Set<String>> solvedByContestId = new HashMap<>();
            long oldestSeenEpoch = Long.MAX_VALUE;
            boolean reachedBeforeMin = false;
            boolean hitPageCap = false;

            for (int page = 0; page < MAX_USER_STATUS_PAGES; page++) {
                int from = page * USER_STATUS_PAGE_SIZE + 1;
                String url = baseUrl() + "/user.status?handle=" + encodedHandle
                        + "&from=" + from + "&count=" + USER_STATUS_PAGE_SIZE;

                JsonNode root = getJsonWithRetry(url);
                String status = root.path("status").asText("");
                if (!"OK".equalsIgnoreCase(status)) {
                    String comment = root.path("comment").asText("Unknown Codeforces API error");
                    CellStatus errStatus = classifyApiComment(comment);
                    String cleanNote = errStatus == CellStatus.INVALID_USER ? "Handle not found on Codeforces" : comment;
                    for (ContestSelection c : contests) {
                        out.put(c.contestKey(), ContestStudentResult.error(
                                registerNumber, studentName, handle, errStatus, hintFor(errStatus), cleanNote
                        ));
                    }
                    return out;
                }

                JsonNode submissions = root.path("result");
                if (!submissions.isArray()) {
                    for (ContestSelection c : contests) {
                        out.put(c.contestKey(), ContestStudentResult.error(
                                registerNumber, studentName, handle,
                                CellStatus.INCOMPLETE, hintFor(CellStatus.INCOMPLETE), "Incomplete response from Codeforces"
                        ));
                    }
                    return out;
                }

                for (JsonNode sub : submissions) {
                    long createdAt = sub.path("creationTimeSeconds").asLong(-1);
                    if (createdAt > 0) {
                        oldestSeenEpoch = Math.min(oldestSeenEpoch, createdAt);
                    }
                    long subContestId = sub.path("contestId").asLong(-1);
                    if (subContestId <= 0) {
                        subContestId = sub.path("problem").path("contestId").asLong(-1);
                    }
                    if (targetContestIds.contains(subContestId)) {
                        String participantType = sub.path("author").path("participantType").asText("");
                        if (LIVE_PARTICIPANT_TYPES.contains(participantType)) {
                            attendedLiveIds.add(subContestId);
                            if ("OK".equalsIgnoreCase(sub.path("verdict").asText(""))) {
                                solvedByContestId
                                        .computeIfAbsent(subContestId, ignored -> new HashSet<>())
                                        .add(buildProblemKey(sub.path("problem")));
                            }
                        }
                    }
                    if (minStartEpoch > 0 && createdAt > 0 && createdAt < minStartEpoch) {
                        reachedBeforeMin = true;
                    }
                }

                if (submissions.size() < USER_STATUS_PAGE_SIZE || reachedBeforeMin) {
                    break;
                }
                if (page == MAX_USER_STATUS_PAGES - 1) {
                    hitPageCap = true;
                }
            }

            for (ContestSelection c : contests) {
                long cid = parseContestId(c.contestCode());
                if (cid <= 0) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            CellStatus.INCOMPLETE, "Invalid contest ID", "Invalid Codeforces contest ID"
                    ));
                    continue;
                }
                if (attendedLiveIds.contains(cid)) {
                    int solvedCount = solvedByContestId.getOrDefault(cid, Set.of()).size();
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Yes", String.valueOf(solvedCount), "Live official participation"
                    ));
                } else if (hitPageCap && c.startTimeSeconds() > 0 && c.startTimeSeconds() < oldestSeenEpoch) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            CellStatus.INCOMPLETE, "History limit reached",
                            "Submission history truncated before contest start"
                    ));
                } else {
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "No", "NA", "Did not participate live"
                    ));
                }
            }
            return out;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
                ));
            }
            return out;
        } catch (HttpBlockedException ex) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.BLOCKED, hintFor(CellStatus.BLOCKED), ex.getMessage()
                ));
            }
            return out;
        } catch (Exception ex) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from Codeforces"
                ));
            }
            return out;
        }
    }

    private long parseContestId(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    /**
     * Fetches one student's live official contest attendance and unique solved problem count.
     */
    public ContestStudentResult fetchContestResult(
            long contestId,
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing Codeforces handle"
            );
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid Codeforces handle format"
            );
        }

        String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        String url = baseUrl() + "/contest.status?contestId=" + contestId + "&handle=" + encodedHandle;

        try {
            JsonNode root = getJsonWithRetry(url);
            String status = root.path("status").asText("");
            if (!"OK".equalsIgnoreCase(status)) {
                String comment = root.path("comment").asText("Unknown Codeforces API error");
                CellStatus errStatus = classifyApiComment(comment);
                return ContestStudentResult.error(registerNumber, studentName, handle, errStatus, hintFor(errStatus), comment);
            }

            JsonNode submissions = root.path("result");
            if (!submissions.isArray()) {
                return ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.INCOMPLETE, "Incomplete API data", "Incomplete response from Codeforces"
                );
            }

            boolean attendedLive = false;
            Set<String> solvedProblems = new HashSet<>();

            for (JsonNode sub : submissions) {
                String participantType = sub.path("author").path("participantType").asText("");
                if (!LIVE_PARTICIPANT_TYPES.contains(participantType)) {
                    continue;
                }
                attendedLive = true;

                if ("OK".equalsIgnoreCase(sub.path("verdict").asText(""))) {
                    JsonNode problem = sub.path("problem");
                    String problemKey = problem.path("contestId").asText("")
                            + ":" + problem.path("index").asText("")
                            + ":" + problem.path("name").asText("");
                    solvedProblems.add(problemKey);
                }
            }

            if (attendedLive) {
                return new ContestStudentResult(
                        registerNumber,
                        studentName,
                        handle,
                        "Yes",
                        String.valueOf(solvedProblems.size()),
                        "Live official participation"
                );
            }

            return new ContestStudentResult(
                    registerNumber,
                    studentName,
                    handle,
                    "No",
                    "NA",
                    "Did not participate live"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
            );
        } catch (HttpBlockedException ex) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.BLOCKED, hintFor(CellStatus.BLOCKED), ex.getMessage()
            );
        } catch (Exception ex) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from Codeforces"
            );
        }
    }

    /**
     * Counts unique problems solved (any verdict=OK submission) within [startDate, endDate] in IST.
     */
    public ContestStudentResult fetchSolvedInIstRange(
            LocalDate startDate,
            LocalDate endDate,
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing Codeforces handle"
            );
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid Codeforces handle format"
            );
        }

        long startEpochInclusive = startDate.atStartOfDay(IST).toEpochSecond();
        long endEpochExclusive = endDate.plusDays(1).atStartOfDay(IST).toEpochSecond();

        try {
            SolvedFetchResult solved = fetchUniqueSolvedBetween(handle, startEpochInclusive, endEpochExclusive);
            if (!solved.ok()) {
                return ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        solved.statusType(), hintFor(solved.statusType()), solved.errorNote()
                );
            }

            String periodLabel = startDate.equals(endDate)
                    ? startDate.toString()
                    : startDate + " to " + endDate;
            return new ContestStudentResult(
                    registerNumber,
                    studentName,
                    handle,
                    "",
                    String.valueOf(solved.solvedCount()),
                    "Unique problems solved (" + periodLabel + " IST)"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
            );
        } catch (HttpBlockedException ex) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.BLOCKED, hintFor(CellStatus.BLOCKED), ex.getMessage()
            );
        } catch (Exception ex) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from Codeforces"
            );
        }
    }

    /**
     * Fetches a student's Codeforces rating and optional all-time unique solved problem count (used for ranking).
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        return fetchProfileStats(registerNumber, studentName, rawHandle, true);
    }

    /**
     * Fetches a student's Codeforces rating and, when requested, their all-time unique solved count.
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle,
            boolean includeSolvedCount
    ) {
        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "Codeforces", "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing Codeforces handle"
            );
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "Codeforces", handle,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid Codeforces handle format"
            );
        }

        String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        String userInfoUrl = baseUrl() + "/user.info?handles=" + encodedHandle;

        try {
            JsonNode infoRoot = getJsonWithRetry(userInfoUrl);
            String infoStatus = infoRoot.path("status").asText("");
            if (!"OK".equalsIgnoreCase(infoStatus)) {
                String comment = infoRoot.path("comment").asText("Unknown Codeforces API error");
                CellStatus errStatus = classifyApiComment(comment);
                String cleanNote = errStatus == CellStatus.INVALID_USER ? "Handle not found on Codeforces" : comment;
                return StudentPlatformStats.error(
                        registerNumber, studentName, "Codeforces", handle,
                        errStatus, hintFor(errStatus), cleanNote
                );
            }

            JsonNode infoResult = infoRoot.path("result");
            if (!infoResult.isArray() || infoResult.isEmpty()) {
                return StudentPlatformStats.error(
                        registerNumber, studentName, "Codeforces", handle,
                        CellStatus.INCOMPLETE, hintFor(CellStatus.INCOMPLETE), "Incomplete response from Codeforces"
                );
            }

            JsonNode userNode = infoResult.get(0);
            boolean hasRating = userNode.has("rating") && !userNode.path("rating").isNull();
            Double rating = hasRating ? userNode.path("rating").asDouble() : null;

            Integer totalSolved = null;
            if (includeSolvedCount) {
                SolvedFetchResult solved = fetchUniqueSolvedBetween(handle, 0L, Long.MAX_VALUE);
                if (!solved.ok()) {
                    return StudentPlatformStats.error(
                            registerNumber, studentName, "Codeforces", handle,
                            solved.statusType(), hintFor(solved.statusType()), solved.errorNote()
                    );
                }
                totalSolved = solved.solvedCount();
            }

            return new StudentPlatformStats(
                    registerNumber,
                    studentName,
                    "Codeforces",
                    handle,
                    rating,
                    totalSolved,
                    hasRating,
                    false,
                    hasRating ? "OK" : "Unrated on Codeforces"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return StudentPlatformStats.error(
                    registerNumber, studentName, "Codeforces", handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
            );
        } catch (HttpBlockedException ex) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "Codeforces", handle,
                    CellStatus.BLOCKED, hintFor(CellStatus.BLOCKED), ex.getMessage()
            );
        } catch (Exception ex) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "Codeforces", handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from Codeforces"
            );
        }
    }

    private SolvedFetchResult fetchUniqueSolvedBetween(
            String handle,
            long startEpochInclusive,
            long endEpochExclusive
    ) throws IOException, InterruptedException {
        String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        Set<String> solvedProblems = new HashSet<>();

        for (int page = 0; page < MAX_USER_STATUS_PAGES; page++) {
            int from = page * USER_STATUS_PAGE_SIZE + 1;
            String url = baseUrl() + "/user.status?handle=" + encodedHandle
                    + "&from=" + from + "&count=" + USER_STATUS_PAGE_SIZE;

            JsonNode root = getJsonWithRetry(url);
            String status = root.path("status").asText("");
            if (!"OK".equalsIgnoreCase(status)) {
                String comment = root.path("comment").asText("Unknown Codeforces API error");
                CellStatus errStatus = classifyApiComment(comment);
                String note = errStatus == CellStatus.INVALID_USER ? "Handle not found on Codeforces" : comment;
                return new SolvedFetchResult(false, 0, errStatus, note);
            }

            JsonNode submissions = root.path("result");
            if (!submissions.isArray()) {
                return new SolvedFetchResult(false, 0, CellStatus.INCOMPLETE, "Incomplete response from Codeforces");
            }

            boolean reachedBeforeWindow = false;
            for (JsonNode sub : submissions) {
                long createdAt = sub.path("creationTimeSeconds").asLong(-1);
                if (createdAt < 0 || createdAt >= endEpochExclusive) {
                    continue;
                }
                if (createdAt < startEpochInclusive) {
                    reachedBeforeWindow = true;
                    break;
                }
                if ("OK".equalsIgnoreCase(sub.path("verdict").asText(""))) {
                    solvedProblems.add(buildProblemKey(sub.path("problem")));
                }
            }

            if (submissions.size() < USER_STATUS_PAGE_SIZE || reachedBeforeWindow) {
                break;
            }
        }

        return new SolvedFetchResult(true, solvedProblems.size(), CellStatus.SUCCESS, "");
    }

    private CellStatus classifyApiComment(String comment) {
        String lower = comment == null ? "" : comment.toLowerCase(Locale.ROOT);
        if (lower.contains("not found")) {
            return CellStatus.INVALID_USER;
        }
        if (lower.contains("limit")) {
            return CellStatus.BLOCKED;
        }
        return CellStatus.TEMP_ERROR;
    }

    private String hintFor(CellStatus status) {
        return switch (status) {
            case INVALID_USER -> "Check username in Excel";
            case BLOCKED -> "Rate limit — use Retry failed only";
            case TEMP_ERROR -> "Temporary failure — use Retry failed only";
            case INCOMPLETE -> "Incomplete API response";
            case SUCCESS -> "";
        };
    }

    private record SolvedFetchResult(boolean ok, int solvedCount, CellStatus statusType, String errorNote) {
    }

    private String buildProblemKey(JsonNode problem) {
        return problem.path("contestId").asText("")
                + ":" + problem.path("index").asText("")
                + ":" + problem.path("name").asText("");
    }

    private List<CodeforcesContest> loadContestList() {
        int cacheMinutes = properties.getCodeforcesContestCacheMinutes();
        synchronized (cacheLock) {
            if (cacheMinutes > 0
                    && !cachedContests.isEmpty()
                    && Instant.now().isBefore(contestsCachedAt.plusSeconds(cacheMinutes * 60L))) {
                return cachedContests;
            }
        }

        String url = baseUrl() + "/contest.list?gym=false";
        try {
            JsonNode root = getJsonWithRetry(url);
            if (!"OK".equalsIgnoreCase(root.path("status").asText(""))) {
                throw new IllegalStateException(root.path("comment").asText("Failed to load Codeforces contest list"));
            }

            JsonNode result = root.path("result");
            if (!result.isArray()) {
                throw new IllegalStateException("Unexpected contest.list response from Codeforces");
            }

            List<CodeforcesContest> parsed = new ArrayList<>();
            for (JsonNode node : result) {
                long id = node.path("id").asLong(0);
                String name = node.path("name").asText("");
                String phase = node.path("phase").asText("");
                long startSec = node.path("startTimeSeconds").asLong(0);
                long durationSec = node.path("durationSeconds").asLong(0);
                String startIst = startSec > 0
                        ? Instant.ofEpochSecond(startSec).atZone(IST).format(IST_TIME_FORMAT)
                        : "";
                parsed.add(new CodeforcesContest(id, name, phase, startSec, startIst, durationSec));
            }

            synchronized (cacheLock) {
                cachedContests = List.copyOf(parsed);
                contestsCachedAt = Instant.now();
            }
            return parsed;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while fetching Codeforces contest list.");
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Could not reach Codeforces to load contests. Please try again shortly.");
        }
    }

    private JsonNode getJsonWithRetry(String url) throws IOException, InterruptedException {
        synchronized (requestSerialLock) {
            IOException lastIo = null;
            for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
                respectRateLimit();
                if (attempt > 0) {
                    Thread.sleep(2_500L * attempt);
                }

                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", "application/json")
                        .GET()
                        .build();

                try {
                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    int code = response.statusCode();

                    if (code == 403 || code == 429) {
                        lastIo = new HttpBlockedException("Codeforces blocked request (HTTP " + code + ")");
                        continue;
                    }
                    if (code == 502 || code == 503 || code == 504) {
                        lastIo = new IOException("Transient HTTP " + code);
                        continue;
                    }

                    JsonNode root = objectMapper.readTree(response.body());
                    String comment = root.path("comment").asText("");
                    if (!"OK".equalsIgnoreCase(root.path("status").asText(""))
                            && comment.toLowerCase(Locale.ROOT).contains("limit")
                            && attempt < MAX_RETRIES) {
                        lastIo = new HttpBlockedException(comment);
                        continue;
                    }
                    return root;
                } catch (IOException ex) {
                    lastIo = ex;
                }
            }
            throw lastIo != null ? lastIo : new IOException("Codeforces request failed");
        }
    }

    private static final class HttpBlockedException extends IOException {
        private HttpBlockedException(String message) {
            super(message);
        }
    }

    private void respectRateLimit() throws InterruptedException {
        long delayMs = properties.getCodeforcesRequestDelayMs();
        if (delayMs <= 0) {
            return;
        }
        synchronized (rateLock) {
            long now = System.currentTimeMillis();
            long elapsed = now - lastRequestEpochMs;
            if (lastRequestEpochMs > 0 && elapsed < delayMs) {
                Thread.sleep(delayMs - elapsed);
            }
            lastRequestEpochMs = System.currentTimeMillis();
        }
    }

    private String baseUrl() {
        String raw = properties.getCodeforcesApiBaseUrl();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }
}
