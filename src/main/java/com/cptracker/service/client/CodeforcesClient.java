package com.cptracker.service.client;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CodeforcesContest;
import com.cptracker.model.ContestStudentResult;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
            return ContestStudentResult.error(registerNumber, studentName, "", "Missing Codeforces handle");
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return ContestStudentResult.error(registerNumber, studentName, handle, "Invalid Codeforces handle format");
        }

        String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        String url = baseUrl() + "/contest.status?contestId=" + contestId + "&handle=" + encodedHandle;

        try {
            JsonNode root = getJsonWithRetry(url);
            String status = root.path("status").asText("");
            if (!"OK".equalsIgnoreCase(status)) {
                String comment = root.path("comment").asText("Unknown Codeforces API error");
                if (comment.toLowerCase(Locale.ROOT).contains("not found")) {
                    return ContestStudentResult.error(registerNumber, studentName, handle, "Handle not found on Codeforces");
                }
                return ContestStudentResult.error(registerNumber, studentName, handle, comment);
            }

            JsonNode submissions = root.path("result");
            if (!submissions.isArray()) {
                return ContestStudentResult.error(registerNumber, studentName, handle, "Incomplete response from Codeforces");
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
            return ContestStudentResult.error(registerNumber, studentName, handle, "Fetch interrupted");
        } catch (Exception ex) {
            return ContestStudentResult.error(registerNumber, studentName, handle, "Failed to fetch from Codeforces");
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
            return ContestStudentResult.error(registerNumber, studentName, "", "Missing Codeforces handle");
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return ContestStudentResult.error(registerNumber, studentName, handle, "Invalid Codeforces handle format");
        }

        long startEpochInclusive = startDate.atStartOfDay(IST).toEpochSecond();
        long endEpochExclusive = endDate.plusDays(1).atStartOfDay(IST).toEpochSecond();
        String encodedHandle = URLEncoder.encode(handle, StandardCharsets.UTF_8);

        Set<String> solvedProblems = new HashSet<>();

        try {
            for (int page = 0; page < MAX_USER_STATUS_PAGES; page++) {
                int from = page * USER_STATUS_PAGE_SIZE + 1;
                String url = baseUrl() + "/user.status?handle=" + encodedHandle
                        + "&from=" + from + "&count=" + USER_STATUS_PAGE_SIZE;

                JsonNode root = getJsonWithRetry(url);
                String status = root.path("status").asText("");
                if (!"OK".equalsIgnoreCase(status)) {
                    String comment = root.path("comment").asText("Unknown Codeforces API error");
                    if (comment.toLowerCase(Locale.ROOT).contains("not found")) {
                        return ContestStudentResult.error(registerNumber, studentName, handle, "Handle not found on Codeforces");
                    }
                    return ContestStudentResult.error(registerNumber, studentName, handle, comment);
                }

                JsonNode submissions = root.path("result");
                if (!submissions.isArray()) {
                    return ContestStudentResult.error(registerNumber, studentName, handle, "Incomplete response from Codeforces");
                }

                boolean reachedBeforeWindow = false;
                for (JsonNode sub : submissions) {
                    long createdAt = sub.path("creationTimeSeconds").asLong(-1);
                    if (createdAt < 0) {
                        continue;
                    }
                    if (createdAt >= endEpochExclusive) {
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

            String periodLabel = startDate.equals(endDate)
                    ? startDate.toString()
                    : startDate + " to " + endDate;
            return new ContestStudentResult(
                    registerNumber,
                    studentName,
                    handle,
                    "",
                    String.valueOf(solvedProblems.size()),
                    "Unique problems solved (" + periodLabel + " IST)"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ContestStudentResult.error(registerNumber, studentName, handle, "Fetch interrupted");
        } catch (Exception ex) {
            return ContestStudentResult.error(registerNumber, studentName, handle, "Failed to fetch from Codeforces");
        }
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

                if (code == 429 || code == 502 || code == 503 || code == 504) {
                    lastIo = new IOException("Transient HTTP " + code);
                    continue;
                }

                JsonNode root = objectMapper.readTree(response.body());
                String comment = root.path("comment").asText("");
                if (!"OK".equalsIgnoreCase(root.path("status").asText(""))
                        && comment.toLowerCase(Locale.ROOT).contains("limit")
                        && attempt < MAX_RETRIES) {
                    continue;
                }
                return root;
            } catch (IOException ex) {
                lastIo = ex;
            }
        }
        throw lastIo != null ? lastIo : new IOException("Codeforces request failed");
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
