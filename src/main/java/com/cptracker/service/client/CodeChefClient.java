package com.cptracker.service.client;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.CodeChefContest;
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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches past contest lists and public profile data from CodeChef using IST dates and rate-limit pacing.
 */
@Service
public class CodeChefClient {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter IST_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm a 'IST'", Locale.ENGLISH);
    private static final Pattern VALID_HANDLE = Pattern.compile("^[A-Za-z0-9_.-]+$");
    private static final Pattern ALL_RATING_PATTERN = Pattern.compile("var\\s+all_rating\\s*=\\s*(\\[.*?]);", Pattern.DOTALL);
    private static final Pattern RATING_NUMBER_PATTERN = Pattern.compile("<div\\s+class=[\"']rating-number[\"']>\\s*([^<]+?)\\s*</div>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOTAL_SOLVED_PATTERN = Pattern.compile("Total\\s+Problems\\s+Solved:\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROBLEMS_SECTION_PATTERN = Pattern.compile("problems-solved[\"'][^>]*>(.*?)</section>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTEST_BLOCK_PATTERN = Pattern.compile("<div\\s+class=[\"']content[\"']>\\s*<h5>(.*?)</h5>\\s*<p>(.*?)</p>\\s*</div>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern PROBLEM_SPAN_PATTERN = Pattern.compile("<span[^>]*>([^<]+)</span>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    public static final String BLOCKED_REASON = "CodeChef blocked request (rate limit / bot check)";

    private static final int CONTEST_PAGE_SIZE = 20;
    private static final int MAX_CONTEST_PAGES = 15;
    private static final int MAX_BLOCK_RETRIES = 3;

    private final TrackerProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final Object requestSerialLock = new Object();
    private long lastRequestEpochMs = 0L;

    private final Object cacheLock = new Object();
    private List<CodeChefContest> cachedContests = List.of();
    private Instant contestsCachedAt = Instant.EPOCH;

    public CodeChefClient(TrackerProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Returns past CodeChef contests whose start date falls on the requested IST date.
     */
    public List<CodeChefContest> getContestsOnIstDate(LocalDate istDate) {
        List<CodeChefContest> allContests = loadPastContests(istDate);
        List<CodeChefContest> matching = new ArrayList<>();

        for (CodeChefContest contest : allContests) {
            if (contest.startTimeSeconds() <= 0) {
                continue;
            }
            LocalDate contestDate = Instant.ofEpochSecond(contest.startTimeSeconds())
                    .atZone(IST)
                    .toLocalDate();
            if (istDate.equals(contestDate)) {
                matching.add(contest);
            }
        }

        matching.sort(Comparator.comparingLong(CodeChefContest::startTimeSeconds));
        return matching;
    }

    /**
     * Returns true when an error note indicates CodeChef blocked or rate-limited the request.
     */
    public static boolean isBlockedReason(String note) {
        return note != null && note.toLowerCase(Locale.ROOT).contains("blocked request");
    }

    /**
     * Fetches one student's CodeChef contest attendance and contest solved count from their public profile.
     */
    public ContestStudentResult fetchContestResult(
            String contestCode,
            String contestName,
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        return fetchContestResult(contestCode, contestName, registerNumber, studentName, rawHandle, null);
    }

    /**
     * Fetches one student's CodeChef profile once (via per-run cache) and evaluates every selected contest.
     */
    public Map<String, ContestStudentResult> fetchContestsForStudent(
            List<ContestSelection> contests,
            String registerNumber,
            String studentName,
            String rawHandle,
            Map<String, ProfileFetchResult> runProfileCache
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
                        CellStatus.INVALID_USER, "Check username in Excel", "Missing CodeChef username"
                ));
            }
            return out;
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.INVALID_USER, "Check username in Excel", "Invalid CodeChef username format"
                ));
            }
            return out;
        }

        try {
            ProfileFetchResult page = fetchProfileHtml(handle, runProfileCache);
            if (!page.found()) {
                for (ContestSelection c : contests) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            page.statusType(), hintFor(page.statusType()), page.errorReason()
                    ));
                }
                return out;
            }

            ParsedProfile profile = parseProfileHtml(page.html());
            if (!profile.validProfile()) {
                for (ContestSelection c : contests) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            CellStatus.INCOMPLETE, "Incomplete profile data", "Incomplete profile data from CodeChef"
                    ));
                }
                return out;
            }

            long nowEpoch = Instant.now().getEpochSecond();
            for (ContestSelection c : contests) {
                String code = c.contestCode() != null ? c.contestCode() : "";
                String name = c.displayTitle();
                boolean inRatingHistory = matchesContestInRatings(profile.ratingEntries(), code, name);
                Integer solvedCount = findSolvedCountForContest(profile.solvedByContest(), name);

                if (solvedCount != null) {
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Yes", String.valueOf(solvedCount),
                            inRatingHistory ? "From CodeChef profile" : "From CodeChef solved history"
                    ));
                } else if (inRatingHistory) {
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Yes", "0", "Attended rated contest (0 solved)"
                    ));
                } else if (c.endTimeSeconds() > 0 && nowEpoch < c.endTimeSeconds() + 86_400L) {
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Pending", "Pending", CellStatus.INCOMPLETE,
                            "Results pending (within 24h)",
                            "Contest ended less than 24h ago — check again later"
                    ));
                } else {
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "No", "NA", "Did not participate in contest"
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
        } catch (Exception ex) {
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from CodeChef"
                ));
            }
            return out;
        }
    }

    /**
     * Fetches one student's CodeChef contest attendance using an optional per-run profile cache.
     */
    public ContestStudentResult fetchContestResult(
            String contestCode,
            String contestName,
            String registerNumber,
            String studentName,
            String rawHandle,
            Map<String, ProfileFetchResult> runProfileCache
    ) {
        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing CodeChef username"
            );
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid CodeChef username format"
            );
        }

        try {
            ProfileFetchResult page = fetchProfileHtml(handle, runProfileCache);
            if (!page.found()) {
                return ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        page.statusType(), hintFor(page.statusType()), page.errorReason()
                );
            }

            ParsedProfile profile = parseProfileHtml(page.html());
            if (!profile.validProfile()) {
                return ContestStudentResult.error(
                        registerNumber, studentName, handle,
                        CellStatus.INCOMPLETE, "Incomplete profile data", "Incomplete profile data from CodeChef"
                );
            }

            boolean inRatingHistory = matchesContestInRatings(profile.ratingEntries(), contestCode, contestName);
            Integer solvedCount = findSolvedCountForContest(profile.solvedByContest(), contestName);

            if (solvedCount != null) {
                return new ContestStudentResult(
                        registerNumber,
                        studentName,
                        handle,
                        "Yes",
                        String.valueOf(solvedCount),
                        inRatingHistory ? "From CodeChef profile" : "From CodeChef solved history"
                );
            }

            if (inRatingHistory) {
                return new ContestStudentResult(
                        registerNumber,
                        studentName,
                        handle,
                        "Yes",
                        "0",
                        "Attended rated contest (0 solved)"
                );
            }

            return new ContestStudentResult(
                    registerNumber,
                    studentName,
                    handle,
                    "No",
                    "NA",
                    "Did not participate in contest"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
            );
        } catch (Exception ex) {
            return ContestStudentResult.error(
                    registerNumber, studentName, handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from CodeChef"
            );
        }
    }

    /**
     * Fetches one student's current CodeChef rating and all-time solved problem count (used for ranking).
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        return fetchProfileStats(registerNumber, studentName, rawHandle, true, null);
    }

    /**
     * Fetches one student's CodeChef stats with optional solved requirement and per-run profile cache.
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle,
            boolean requireSolvedCount,
            Map<String, ProfileFetchResult> runProfileCache
    ) {
        String handle = rawHandle == null ? "" : rawHandle.trim();
        if (handle.isEmpty()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "CodeChef", "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing CodeChef username"
            );
        }
        if (!VALID_HANDLE.matcher(handle).matches()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "CodeChef", handle,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid CodeChef username format"
            );
        }

        try {
            ProfileFetchResult page = fetchProfileHtml(handle, runProfileCache);
            if (!page.found()) {
                return StudentPlatformStats.error(
                        registerNumber, studentName, "CodeChef", handle,
                        page.statusType(), hintFor(page.statusType()), page.errorReason()
                );
            }

            ParsedProfile profile = parseProfileHtml(page.html());
            if (!profile.validProfile() || (requireSolvedCount && profile.totalSolved() == null)) {
                return StudentPlatformStats.error(
                        registerNumber, studentName, "CodeChef", handle,
                        CellStatus.INCOMPLETE, "Incomplete profile data", "Incomplete profile data from CodeChef"
                );
            }

            boolean hasRating = profile.currentRating() != null && profile.currentRating() > 0;
            return new StudentPlatformStats(
                    registerNumber,
                    studentName,
                    "CodeChef",
                    handle,
                    hasRating ? profile.currentRating().doubleValue() : null,
                    profile.totalSolved(),
                    hasRating,
                    false,
                    hasRating ? "OK" : "Unrated on CodeChef"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return StudentPlatformStats.error(
                    registerNumber, studentName, "CodeChef", handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Fetch interrupted"
            );
        } catch (Exception ex) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "CodeChef", handle,
                    CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from CodeChef"
            );
        }
    }

    private List<CodeChefContest> loadPastContests(LocalDate targetIstDate) {
        int cacheMinutes = properties.getCodechefContestCacheMinutes();
        synchronized (cacheLock) {
            if (cacheMinutes > 0
                    && !cachedContests.isEmpty()
                    && Instant.now().isBefore(contestsCachedAt.plusSeconds(cacheMinutes * 60L))) {
                LocalDate oldestCached = Instant.ofEpochSecond(
                                cachedContests.get(cachedContests.size() - 1).startTimeSeconds())
                        .atZone(IST)
                        .toLocalDate();
                if (!targetIstDate.isBefore(oldestCached)) {
                    return cachedContests;
                }
            }
        }

        List<CodeChefContest> collected = new ArrayList<>();
        try {
            for (int page = 0; page < MAX_CONTEST_PAGES; page++) {
                int offset = page * CONTEST_PAGE_SIZE;
                String url = baseUrl() + "/api/list/contests/past?sort_by=START&sorting_order=desc&offset="
                        + offset + "&mode=all";

                HttpResponse<String> response = sendGetWithRetry(url, "application/json");
                if (response.statusCode() == 403 || isBotChallenge(response.body())) {
                    throw new IllegalStateException("CodeChef blocked contest lookup (bot check). Please try again shortly.");
                }
                if (response.statusCode() >= 400) {
                    throw new IllegalStateException("Could not load CodeChef contests (HTTP " + response.statusCode() + ").");
                }

                JsonNode root = objectMapper.readTree(response.body());
                JsonNode contests = root.path("contests");
                if (!contests.isArray() || contests.isEmpty()) {
                    break;
                }

                boolean reachedOlderThanTarget = false;
                for (JsonNode c : contests) {
                    String code = c.path("contest_code").asText("").trim();
                    String name = c.path("contest_name").asText("").trim();
                    String startIso = c.path("contest_start_date_iso").asText("").trim();
                    String endIso = c.path("contest_end_date_iso").asText("").trim();
                    if (code.isEmpty() || startIso.isEmpty()) {
                        continue;
                    }

                    long startSec = OffsetDateTime.parse(startIso).toEpochSecond();
                    long endSec = !endIso.isEmpty() ? OffsetDateTime.parse(endIso).toEpochSecond() : startSec;
                    long durationSec = Math.max(0L, endSec - startSec);
                    String startIst = Instant.ofEpochSecond(startSec).atZone(IST).format(IST_TIME_FORMAT);

                    collected.add(new CodeChefContest(code, name, startSec, startIst, durationSec));

                    LocalDate entryDate = Instant.ofEpochSecond(startSec).atZone(IST).toLocalDate();
                    if (entryDate.isBefore(targetIstDate)) {
                        reachedOlderThanTarget = true;
                    }
                }

                if (contests.size() < CONTEST_PAGE_SIZE || reachedOlderThanTarget) {
                    break;
                }
            }

            synchronized (cacheLock) {
                cachedContests = List.copyOf(collected);
                contestsCachedAt = Instant.now();
            }
            return collected;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while fetching CodeChef contests.");
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Could not reach CodeChef to load contests. Please try again shortly.");
        }
    }

    private ProfileFetchResult fetchProfileHtml(String handle, Map<String, ProfileFetchResult> runProfileCache)
            throws IOException, InterruptedException {
        String cacheKey = handle.toLowerCase(Locale.ROOT);
        if (runProfileCache != null) {
            ProfileFetchResult cached = runProfileCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        String encoded = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        String url = baseUrl() + "/users/" + encoded;

        HttpResponse<String> response = sendGetWithRetry(url, "text/html,application/xhtml+xml");
        int status = response.statusCode();
        String body = response.body() != null ? response.body() : "";

        ProfileFetchResult result;
        if (status == 404 || body.contains("The username specified does not exist")) {
            result = new ProfileFetchResult(false, "", "Username not found on CodeChef", CellStatus.INVALID_USER);
        } else if (status == 403 || status == 429 || isBotChallenge(body)) {
            result = new ProfileFetchResult(false, "", BLOCKED_REASON, CellStatus.BLOCKED);
        } else if (status >= 400) {
            result = new ProfileFetchResult(false, "", "CodeChef returned HTTP " + status, CellStatus.TEMP_ERROR);
        } else {
            result = new ProfileFetchResult(true, body, "", CellStatus.SUCCESS);
        }

        if (runProfileCache != null) {
            runProfileCache.put(cacheKey, result);
        }
        return result;
    }

    private String hintFor(CellStatus status) {
        return switch (status) {
            case INVALID_USER -> "Check username in Excel";
            case BLOCKED -> "Rate limit / bot check — use Retry failed only";
            case TEMP_ERROR -> "Temporary failure — use Retry failed only";
            case INCOMPLETE -> "Incomplete profile data";
            case SUCCESS -> "";
        };
    }

    private HttpResponse<String> sendGetWithRetry(String url, String acceptHeader)
            throws IOException, InterruptedException {
        synchronized (requestSerialLock) {
            IOException lastIo = null;
            for (int attempt = 0; attempt <= MAX_BLOCK_RETRIES; attempt++) {
                if (attempt == 0) {
                    respectRateLimit();
                }

                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", acceptHeader)
                        .GET()
                        .build();

                try {
                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    lastRequestEpochMs = System.currentTimeMillis();

                    int code = response.statusCode();
                    String body = response.body() != null ? response.body() : "";
                    boolean blocked = code == 403 || code == 429 || isBotChallenge(body);
                    boolean transientErr = code == 502 || code == 503 || code == 504;

                    if ((blocked || transientErr) && attempt < MAX_BLOCK_RETRIES) {
                        long waitMs = computeRetryWaitMs(attempt, response);
                        if (waitMs > 0) {
                            Thread.sleep(waitMs);
                        }
                        lastRequestEpochMs = System.currentTimeMillis();
                        continue;
                    }
                    return response;
                } catch (IOException ex) {
                    lastIo = ex;
                    if (attempt < MAX_BLOCK_RETRIES) {
                        long waitMs = backoffForAttempt(attempt);
                        if (waitMs > 0) {
                            Thread.sleep(waitMs);
                        }
                        lastRequestEpochMs = System.currentTimeMillis();
                    }
                }
            }
            throw lastIo != null ? lastIo : new IOException("CodeChef request failed");
        }
    }

    private long computeRetryWaitMs(int failedAttempt, HttpResponse<String> response) {
        long backoffMs = backoffForAttempt(failedAttempt);
        long retryAfterMs = parseRetryAfterMs(response.headers().firstValue("Retry-After").orElse(""));
        return Math.max(backoffMs, retryAfterMs);
    }

    private long backoffForAttempt(int failedAttempt) {
        List<Long> schedule = properties.getCodechefBlockBackoffMs();
        if (schedule == null || schedule.isEmpty()) {
            return switch (failedAttempt) {
                case 0 -> 10_000L;
                case 1 -> 30_000L;
                default -> 60_000L;
            };
        }
        int idx = Math.min(failedAttempt, schedule.size() - 1);
        return Math.max(0L, schedule.get(idx));
    }

    private long parseRetryAfterMs(String rawHeader) {
        if (rawHeader == null || rawHeader.isBlank()) {
            return 0L;
        }
        String trimmed = rawHeader.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            return Math.max(0L, seconds * 1_000L);
        } catch (NumberFormatException ignored) {
            // Try HTTP-date format below.
        }
        try {
            ZonedDateTime target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
            return Math.max(0L, target.toInstant().toEpochMilli() - System.currentTimeMillis());
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private ParsedProfile parseProfileHtml(String html) {
        Integer currentRating = null;
        Matcher ratingMatcher = RATING_NUMBER_PATTERN.matcher(html);
        if (ratingMatcher.find()) {
            String rawRating = ratingMatcher.group(1).trim();
            try {
                currentRating = Integer.parseInt(rawRating.replaceAll("[^0-9-]", ""));
            } catch (NumberFormatException ignored) {
                currentRating = null;
            }
        }

        Integer totalSolved = null;
        Matcher totalMatcher = TOTAL_SOLVED_PATTERN.matcher(html);
        if (totalMatcher.find()) {
            totalSolved = Integer.parseInt(totalMatcher.group(1));
        }

        List<RatingEntry> ratingEntries = new ArrayList<>();
        boolean hasRatingArray = false;
        Matcher allRatingMatcher = ALL_RATING_PATTERN.matcher(html);
        if (allRatingMatcher.find()) {
            hasRatingArray = true;
            try {
                JsonNode arr = objectMapper.readTree(allRatingMatcher.group(1));
                if (arr.isArray()) {
                    for (JsonNode item : arr) {
                        ratingEntries.add(new RatingEntry(
                                item.path("code").asText("").trim(),
                                item.path("name").asText("").trim()
                        ));
                    }
                }
            } catch (Exception ignored) {
                // Keep empty ratingEntries if malformed.
            }
        }

        Map<String, Integer> solvedByContest = new LinkedHashMap<>();
        boolean hasSolvedSection = false;
        Matcher sectionMatcher = PROBLEMS_SECTION_PATTERN.matcher(html);
        if (sectionMatcher.find()) {
            hasSolvedSection = true;
            String sectionHtml = sectionMatcher.group(1);
            Matcher blockMatcher = CONTEST_BLOCK_PATTERN.matcher(sectionHtml);
            while (blockMatcher.find()) {
                String heading = stripHtml(blockMatcher.group(1));
                String body = blockMatcher.group(2);
                if (heading.isEmpty()) {
                    continue;
                }
                int count = countSolvedProblemsInBlock(body);
                solvedByContest.put(normalizeContestName(heading), count);
            }
        }

        boolean valid = totalSolved != null || hasRatingArray || hasSolvedSection || currentRating != null;
        return new ParsedProfile(valid, currentRating, totalSolved, ratingEntries, solvedByContest);
    }

    private int countSolvedProblemsInBlock(String paragraphHtml) {
        int spans = 0;
        Matcher spanMatcher = PROBLEM_SPAN_PATTERN.matcher(paragraphHtml);
        while (spanMatcher.find()) {
            String inner = stripHtml(spanMatcher.group(1));
            if (!inner.isEmpty() && !inner.equals(",")) {
                spans++;
            }
        }
        if (spans > 0) {
            return spans;
        }
        String plain = stripHtml(paragraphHtml);
        if (plain.isEmpty()) {
            return 0;
        }
        String[] parts = plain.split(",");
        int count = 0;
        for (String p : parts) {
            if (!p.trim().isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private boolean matchesContestInRatings(List<RatingEntry> entries, String contestCode, String contestName) {
        String targetCode = contestCode == null ? "" : contestCode.trim().toUpperCase(Locale.ROOT);
        String targetBaseName = normalizeContestName(contestName);

        for (RatingEntry entry : entries) {
            String entryCode = entry.code().toUpperCase(Locale.ROOT);
            if (!targetCode.isEmpty() && (entryCode.equals(targetCode)
                    || (entryCode.startsWith(targetCode) && entryCode.length() == targetCode.length() + 1))) {
                return true;
            }
            String entryBaseName = normalizeContestName(entry.name());
            if (!targetBaseName.isEmpty() && !entryBaseName.isEmpty()
                    && (entryBaseName.equals(targetBaseName)
                    || entryBaseName.contains(targetBaseName)
                    || targetBaseName.contains(entryBaseName))) {
                return true;
            }
        }
        return false;
    }

    private Integer findSolvedCountForContest(Map<String, Integer> solvedByContest, String contestName) {
        String targetBaseName = normalizeContestName(contestName);
        if (targetBaseName.isEmpty()) {
            return null;
        }
        Integer exact = solvedByContest.get(targetBaseName);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Integer> entry : solvedByContest.entrySet()) {
            String key = entry.getKey();
            if (!key.isEmpty() && !"practice".equals(key)
                    && (key.contains(targetBaseName) || targetBaseName.contains(key))) {
                return entry.getValue();
            }
        }
        return null;
    }

    private String normalizeContestName(String raw) {
        if (raw == null) {
            return "";
        }
        // Strip parenthesized suffixes like "(Rated till 6 Star)" or "(Rated)" and extra punctuation/spaces.
        String noParens = raw.replaceAll("\\([^)]*\\)", " ");
        return noParens.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    private String stripHtml(String raw) {
        if (raw == null) {
            return "";
        }
        return HTML_TAG_PATTERN.matcher(raw).replaceAll(" ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .trim()
                .replaceAll("\\s+", " ");
    }

    private boolean isBotChallenge(String body) {
        if (body == null) {
            return false;
        }
        return body.contains("_cf_chl_opt") || body.contains("Just a moment...");
    }

    private void respectRateLimit() throws InterruptedException {
        long baseDelayMs = properties.getCodechefRequestDelayMs();
        if (baseDelayMs <= 0) {
            return;
        }
        long jitterBound = Math.max(0L, properties.getCodechefRequestJitterMs());
        long jitterMs = jitterBound > 0 ? ThreadLocalRandom.current().nextLong(0L, jitterBound + 1L) : 0L;
        long targetDelayMs = baseDelayMs + jitterMs;

        long now = System.currentTimeMillis();
        long elapsed = now - lastRequestEpochMs;
        if (lastRequestEpochMs > 0 && elapsed < targetDelayMs) {
            Thread.sleep(targetDelayMs - elapsed);
        }
        lastRequestEpochMs = System.currentTimeMillis();
    }

    private String baseUrl() {
        String raw = properties.getCodechefBaseUrl();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    public record ProfileFetchResult(boolean found, String html, String errorReason, CellStatus statusType) {
    }

    private record RatingEntry(String code, String name) {
    }

    private record ParsedProfile(
            boolean validProfile,
            Integer currentRating,
            Integer totalSolved,
            List<RatingEntry> ratingEntries,
            Map<String, Integer> solvedByContest
    ) {
    }
}
