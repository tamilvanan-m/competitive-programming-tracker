package com.cptracker.service.client;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.CodeChefContest;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.StudentPlatformStats;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Fetches past contest lists and public profile data from CodeChef sequentially using IST dates,
 * honest headers, HTTP/2 + gzip keep-alive, request-start adaptive pacing, and timing logs.
 */
@Service
public class CodeChefClient {

    private static final Logger log = LoggerFactory.getLogger(CodeChefClient.class);

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final String BLOCKED_REASON = "CodeChef blocked request (rate limit / bot check)";
    public static final String CIRCUIT_BREAKER_REASON =
            "CodeChef paused after 4 consecutive blocked students (blocked)";
    private static final String HONEST_USER_AGENT = "CPTracker/1.0 (+competitive-programming-tracker)";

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

    private static final int CONTEST_PAGE_SIZE = 20;
    private static final int MAX_CONTEST_PAGES = 15;
    private static final int MAX_RECENT_PAGES = 3;
    private static final int MAX_BLOCK_RETRIES = 3;
    private static final long MAX_HONORED_RETRY_AFTER_MS = 120_000L;
    private static final long RECENT_UNCERTAIN_MARGIN_SECONDS = 3_600L;
    private static final long RECENT_PRIMARY_WINDOW_SECONDS = 7L * 86_400L;
    private static final long PROFILE_FIRST_AFTER_SECONDS = 12L * 3_600L;

    private static final DateTimeFormatter RECENT_TIME_FORMAT =
            DateTimeFormatter.ofPattern("hh:mm a dd/MM/yy", Locale.ENGLISH);
    private static final Pattern TR_PATTERN = Pattern.compile("<tr[^>]*>(.*?)</tr>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_ATTR_PATTERN = Pattern.compile("title=['\"]([^'\"]*)['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF_PROBLEM_PATTERN = Pattern.compile("href=['\"]/([^/'\"]+)/problems/([^/'\"?#]+)['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCORE_PATTERN = Pattern.compile("\\((\\d+(?:\\.\\d+)?)\\)");
    private static final Pattern RELATIVE_TIME_PATTERN = Pattern.compile(
            "^(\\d+|a|an)\\s+(second|minute|hour|day|week|month|year)s?\\s+ago$",
            Pattern.CASE_INSENSITIVE
    );

    private final TrackerProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final PlatformRateLimiter rateLimiter;
    private long lastRequestStartEpochMs = 0L;

    private final Object cacheLock = new Object();
    private List<CodeChefContest> cachedContests = List.of();
    private Instant contestsCachedAt = Instant.EPOCH;

    public CodeChefClient(TrackerProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.rateLimiter = new PlatformRateLimiter(
                "CodeChef",
                properties.getCodechefMaxConcurrentRequests(),
                properties.getCodechefMinDelayMs(),
                3_000L,
                properties.getClientMaxRetries()
        );
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Creates a fresh per-run session owning adaptive delay state, case-insensitive profile cache,
     * circuit-breaker streak, and timing breakdown metrics.
     */
    public RunSession newRunSession() {
        return new RunSession(
                properties.getCodechefRequestDelayMs(),
                properties.getCodechefRequestJitterMs(),
                properties.getCodechefMinDelayMs(),
                properties.getCodechefMaxDelayMs(),
                properties.getCodechefSpeedupStreak(),
                properties.getCodechefSpeedupFactor(),
                properties.getCodechefCircuitBreakerLimit(),
                null
        );
    }

    /**
     * Wraps an existing caller-supplied profile cache map in a RunSession so legacy signatures benefit
     * from adaptive pacing, timing logs, and ETA tracking.
     */
    public RunSession newRunSession(Map<String, ProfileFetchResult> externalCache) {
        return new RunSession(
                properties.getCodechefRequestDelayMs(),
                properties.getCodechefRequestJitterMs(),
                properties.getCodechefMinDelayMs(),
                properties.getCodechefMaxDelayMs(),
                properties.getCodechefSpeedupStreak(),
                properties.getCodechefSpeedupFactor(),
                properties.getCodechefCircuitBreakerLimit(),
                externalCache
        );
    }

    /**
     * Returns past CodeChef contests whose start date falls on the requested IST date.
     * Contests are cached so the list is fetched once per run rather than once per student.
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
        if (note == null) {
            return false;
        }
        String lower = note.toLowerCase(Locale.ROOT);
        return lower.contains("blocked request") || lower.contains("paused after") && lower.contains("blocked");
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
        return fetchContestResult(contestCode, contestName, registerNumber, studentName, rawHandle, (Map<String, ProfileFetchResult>) null);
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
        return fetchContestsForStudent(contests, registerNumber, studentName, rawHandle, newRunSession(runProfileCache));
    }

    /**
     * Fetches one student's CodeChef profile once using the active RunSession and evaluates every selected contest.
     */
    public Map<String, ContestStudentResult> fetchContestsForStudent(
            List<ContestSelection> contests,
            String registerNumber,
            String studentName,
            String rawHandle,
            RunSession session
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
            long nowEpoch = Instant.now().getEpochSecond();
            List<ContestSelection> needsProfileFallback = new ArrayList<>();
            List<ContestSelection> recentEligible = new ArrayList<>();
            Set<String> unpublishedProfileFirstKeys = new HashSet<>();

            for (ContestSelection c : contests) {
                boolean hasWindow = c.startTimeSeconds() > 0 && c.endTimeSeconds() >= c.startTimeSeconds();
                boolean isRecent = hasWindow && nowEpoch <= c.endTimeSeconds() + RECENT_PRIMARY_WINDOW_SECONDS;
                boolean olderThan12h = hasWindow && nowEpoch >= c.endTimeSeconds() + PROFILE_FIRST_AFTER_SECONDS;
                boolean confirmedPublished = session.isContestPublished(c.contestKey());
                if (isRecent && !session.isRecentActivityBlocked() && !olderThan12h && !confirmedPublished) {
                    recentEligible.add(c);
                } else {
                    needsProfileFallback.add(c);
                    if (isRecent && !confirmedPublished) {
                        unpublishedProfileFirstKeys.add(c.contestKey());
                    }
                }
            }

            if (!recentEligible.isEmpty()) {
                long earliestStart = recentEligible.stream()
                        .mapToLong(ContestSelection::startTimeSeconds)
                        .min()
                        .orElse(0L);
                RecentActivityFetch recent = fetchRecentActivity(handle, earliestStart, nowEpoch, session);
                if (recent.invalidUser()) {
                    for (ContestSelection c : contests) {
                        out.put(c.contestKey(), ContestStudentResult.error(
                                registerNumber, studentName, handle,
                                CellStatus.INVALID_USER, hintFor(CellStatus.INVALID_USER),
                                "Username not found on CodeChef"
                        ));
                    }
                    return out;
                }
                if (recent.blocked()) {
                    // Stop using /recent/user for the rest of this run; fall back to profile-page method below.
                    session.markRecentActivityBlocked();
                    for (ContestSelection c : recentEligible) {
                        needsProfileFallback.add(c);
                    }
                } else {
                    for (ContestSelection c : recentEligible) {
                        ContestStudentResult evaluated = evaluateContestFromRecentActivity(
                                c, recent, registerNumber, studentName, handle, session
                        );
                        if (evaluated != null) {
                            out.put(c.contestKey(), evaluated);
                        } else {
                            needsProfileFallback.add(c);
                        }
                    }
                }
            }

            if (needsProfileFallback.isEmpty()) {
                return out;
            }

            ProfileFetchOutcome fetch = fetchProfileHtml(handle, session);
            ProfileFetchResult page = fetch.result();
            if (!page.found()) {
                logStudentTiming(handle, fetch, 0L);
                for (ContestSelection c : needsProfileFallback) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            page.statusType(), hintFor(page.statusType()), page.errorReason()
                    ));
                }
                return out;
            }

            long parseStart = System.currentTimeMillis();
            ParsedProfile profile = parseProfileHtml(page.html(), true);
            long parseMs = System.currentTimeMillis() - parseStart;
            session.recordParseMs(parseMs);
            logStudentTiming(handle, fetch, parseMs);

            if (!profile.validProfile()) {
                for (ContestSelection c : needsProfileFallback) {
                    out.put(c.contestKey(), ContestStudentResult.error(
                            registerNumber, studentName, handle,
                            CellStatus.INCOMPLETE, "Incomplete profile data", "Incomplete profile data from CodeChef"
                    ));
                }
                return out;
            }

            List<ContestSelection> fallbackToRecent = new ArrayList<>();
            for (ContestSelection c : needsProfileFallback) {
                String code = c.contestCode() != null ? c.contestCode() : "";
                String name = c.displayTitle();
                boolean inRatingHistory = matchesContestInRatings(profile.ratingEntries(), code, name);
                Integer solvedCount = findSolvedCountForContest(profile.solvedByContest(), name);
                boolean confirmedPublished = session.isContestPublished(c.contestKey());

                if (solvedCount != null) {
                    session.markContestPublished(c.contestKey());
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Yes", String.valueOf(solvedCount),
                            inRatingHistory ? "From CodeChef profile" : "From CodeChef solved history"
                    ));
                } else if (inRatingHistory) {
                    session.markContestPublished(c.contestKey());
                    out.put(c.contestKey(), new ContestStudentResult(
                            registerNumber, studentName, handle,
                            "Yes", "0", "Attended rated contest (0 solved)"
                    ));
                } else if (unpublishedProfileFirstKeys.contains(c.contestKey())
                        && !session.isRecentActivityBlocked()
                        && c.endTimeSeconds() > 0 && nowEpoch < c.endTimeSeconds() + 86_400L) {
                    // 12h-24h window and not yet confirmed published for anyone in this batch:
                    // fall back to /recent/user rather than wrongly marking No/Pending.
                    fallbackToRecent.add(c);
                } else if (c.endTimeSeconds() > 0 && nowEpoch < c.endTimeSeconds() + 86_400L && !confirmedPublished) {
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

            if (!fallbackToRecent.isEmpty()) {
                long earliestStart = fallbackToRecent.stream()
                        .mapToLong(ContestSelection::startTimeSeconds)
                        .min()
                        .orElse(0L);
                RecentActivityFetch recent = fetchRecentActivity(handle, earliestStart, nowEpoch, session);
                if (recent.invalidUser()) {
                    for (ContestSelection c : fallbackToRecent) {
                        out.put(c.contestKey(), ContestStudentResult.error(
                                registerNumber, studentName, handle,
                                CellStatus.INVALID_USER, hintFor(CellStatus.INVALID_USER),
                                "Username not found on CodeChef"
                        ));
                    }
                } else {
                    if (recent.blocked()) {
                        session.markRecentActivityBlocked();
                    }
                    for (ContestSelection c : fallbackToRecent) {
                        ContestStudentResult evaluated = recent.blocked() ? null : evaluateContestFromRecentActivity(
                                c, recent, registerNumber, studentName, handle, session
                        );
                        if (evaluated != null) {
                            out.put(c.contestKey(), evaluated);
                        } else {
                            out.put(c.contestKey(), new ContestStudentResult(
                                    registerNumber, studentName, handle,
                                    "Pending", "Pending", CellStatus.INCOMPLETE,
                                    "Results pending (within 24h)",
                                    "Contest ended less than 24h ago — check again later"
                            ));
                        }
                    }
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
        ContestSelection single = new ContestSelection(
                "CodeChef", contestCode, contestName, "", 0L, 0L, "", ""
        );
        Map<String, ContestStudentResult> map = fetchContestsForStudent(
                List.of(single), registerNumber, studentName, rawHandle, newRunSession(runProfileCache)
        );
        return map.values().stream().findFirst().orElseGet(() -> ContestStudentResult.error(
                registerNumber, studentName, rawHandle == null ? "" : rawHandle.trim(),
                CellStatus.TEMP_ERROR, hintFor(CellStatus.TEMP_ERROR), "Failed to fetch from CodeChef"
        ));
    }

    /**
     * Fetches one student's current CodeChef rating and all-time solved problem count (used for ranking).
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle
    ) {
        return fetchProfileStats(registerNumber, studentName, rawHandle, true, newRunSession());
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
        return fetchProfileStats(registerNumber, studentName, rawHandle, requireSolvedCount, newRunSession(runProfileCache));
    }

    /**
     * Fetches one student's CodeChef stats using the active RunSession.
     * When requireSolvedCount is false (Rating-only ranking), skips parsing the problems-solved HTML section.
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawHandle,
            boolean requireSolvedCount,
            RunSession session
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
            ProfileFetchOutcome fetch = fetchProfileHtml(handle, session);
            ProfileFetchResult page = fetch.result();
            if (!page.found()) {
                logStudentTiming(handle, fetch, 0L);
                return StudentPlatformStats.error(
                        registerNumber, studentName, "CodeChef", handle,
                        page.statusType(), hintFor(page.statusType()), page.errorReason()
                );
            }

            long parseStart = System.currentTimeMillis();
            // CodeChef serves one HTML page per user; skip regex parsing of unused solved blocks for rating-only runs.
            ParsedProfile profile = parseProfileHtml(page.html(), requireSolvedCount);
            long parseMs = System.currentTimeMillis() - parseStart;
            session.recordParseMs(parseMs);
            logStudentTiming(handle, fetch, parseMs);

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

    /**
     * Parses a CodeChef user profile page. Exposed package-privately for focused tests.
     */
    ParsedProfile parseProfileHtml(String html, boolean includeSolvedSection) {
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
        if (includeSolvedSection) {
            Matcher totalMatcher = TOTAL_SOLVED_PATTERN.matcher(html);
            if (totalMatcher.find()) {
                totalSolved = Integer.parseInt(totalMatcher.group(1));
            }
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
        if (includeSolvedSection) {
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
        }

        boolean valid = totalSolved != null || hasRatingArray || hasSolvedSection || currentRating != null;
        return new ParsedProfile(valid, currentRating, totalSolved, ratingEntries, solvedByContest);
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

        RunSession lookupSession = newRunSession();
        List<CodeChefContest> collected = new ArrayList<>();
        try {
            for (int page = 0; page < MAX_CONTEST_PAGES; page++) {
                int offset = page * CONTEST_PAGE_SIZE;
                String url = baseUrl() + "/api/list/contests/past?sort_by=START&sorting_order=desc&offset="
                        + offset + "&mode=all";

                DecodedResponse response = sendGetWithRetry(url, "application/json", lookupSession);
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

    private RecentActivityFetch fetchRecentActivity(
            String handle,
            long earliestContestStartEpoch,
            long fetchNowEpoch,
            RunSession session
    ) throws IOException, InterruptedException {
        List<RecentSubmission> collected = new ArrayList<>();
        boolean reachedOlderThanStart = false;
        boolean reachedEndOfHistory = false;
        String encoded = URLEncoder.encode(handle, StandardCharsets.UTF_8);

        for (int page = 0; page < MAX_RECENT_PAGES; page++) {
            String url = baseUrl() + "/recent/user?page=" + page + "&user_handle=" + encoded;
            DecodedResponse response = sendGetWithRetry(url, "application/json", session);
            int status = response.statusCode();
            String body = response.body() != null ? response.body() : "";

            if (status == 404) {
                return new RecentActivityFetch(List.of(), false, false, false, true);
            }
            if (status == 403 || status == 429 || isBotChallenge(body)) {
                return new RecentActivityFetch(List.of(), false, false, true, false);
            }
            if (status >= 400) {
                return new RecentActivityFetch(collected, false, false, false, false);
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(body);
            } catch (Exception ex) {
                return new RecentActivityFetch(collected, false, false, false, false);
            }

            int maxPage = root.path("max_page").asInt(0);
            String html = root.path("content").asText("");
            List<RecentSubmission> pageRows = parseRecentActivityHtml(html, fetchNowEpoch);
            if (pageRows.isEmpty()) {
                reachedEndOfHistory = true;
                break;
            }

            for (RecentSubmission sub : pageRows) {
                collected.add(sub);
                if (sub.epochSeconds() > 0 && sub.epochSeconds() < earliestContestStartEpoch
                        && !(sub.isRelative() && Math.abs(sub.epochSeconds() - earliestContestStartEpoch) <= RECENT_UNCERTAIN_MARGIN_SECONDS)) {
                    reachedOlderThanStart = true;
                }
            }

            if (reachedOlderThanStart || page + 1 >= maxPage) {
                if (page + 1 >= maxPage) {
                    reachedEndOfHistory = true;
                }
                break;
            }
        }

        return new RecentActivityFetch(collected, reachedOlderThanStart, reachedEndOfHistory, false, false);
    }

    private List<RecentSubmission> parseRecentActivityHtml(String html, long fetchNowEpoch) {
        List<RecentSubmission> out = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return out;
        }
        Matcher trMatcher = TR_PATTERN.matcher(html);
        boolean firstRow = true;
        while (trMatcher.find()) {
            String rowHtml = trMatcher.group(1);
            if (firstRow && rowHtml.toLowerCase(Locale.ROOT).contains("<th")) {
                firstRow = false;
                continue;
            }
            firstRow = false;

            String contestSlug = "";
            String problemCode = "";
            Matcher hrefMatcher = HREF_PROBLEM_PATTERN.matcher(rowHtml);
            if (hrefMatcher.find()) {
                contestSlug = hrefMatcher.group(1).trim().toUpperCase(Locale.ROOT);
                problemCode = hrefMatcher.group(2).trim().toUpperCase(Locale.ROOT);
            }

            List<String> titles = new ArrayList<>();
            Matcher titleMatcher = TITLE_ATTR_PATTERN.matcher(rowHtml);
            while (titleMatcher.find()) {
                String t = titleMatcher.group(1).trim();
                if (!t.isEmpty()) {
                    titles.add(t);
                }
            }

            long epochSeconds = 0L;
            boolean isRelative = false;
            boolean accepted = false;
            Double score = null;
            boolean foundVerdict = false;

            for (String title : titles) {
                String lower = title.toLowerCase(Locale.ROOT);
                if (epochSeconds <= 0) {
                    ParsedRecentTime parsed = parseRecentTimestamp(title, fetchNowEpoch);
                    if (parsed != null) {
                        epochSeconds = parsed.epochSeconds();
                        isRelative = parsed.isRelative();
                        continue;
                    }
                }
                Matcher scoreMatcher = SCORE_PATTERN.matcher(title);
                if (score == null && scoreMatcher.matches()) {
                    try {
                        score = Double.parseDouble(scoreMatcher.group(1));
                    } catch (NumberFormatException ignored) {
                        score = null;
                    }
                    continue;
                }
                if (!foundVerdict && (lower.equals("accepted") || lower.contains("accepted")
                        || lower.contains("wrong answer") || lower.contains("time limit")
                        || lower.contains("runtime error") || lower.contains("compilation error")
                        || lower.contains("memory limit") || lower.contains("partial"))) {
                    foundVerdict = true;
                    accepted = lower.equals("accepted") || (lower.contains("accepted") && !lower.contains("partial"));
                }
            }

            if (problemCode.isEmpty() && titles.size() >= 2) {
                problemCode = titles.get(1).trim().toUpperCase(Locale.ROOT);
            }
            if (!problemCode.isEmpty() && epochSeconds > 0) {
                out.add(new RecentSubmission(epochSeconds, isRelative, contestSlug, problemCode, accepted, score));
            }
        }
        return out;
    }

    private ParsedRecentTime parseRecentTimestamp(String raw, long fetchNowEpoch) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            LocalDateTime ldt = LocalDateTime.parse(trimmed.toUpperCase(Locale.ROOT), RECENT_TIME_FORMAT);
            return new ParsedRecentTime(ldt.atZone(IST).toEpochSecond(), false);
        } catch (Exception ignored) {
            // Try relative time below.
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("just now".equals(lower)) {
            return new ParsedRecentTime(fetchNowEpoch, true);
        }
        if ("yesterday".equals(lower)) {
            return new ParsedRecentTime(fetchNowEpoch - 86_400L, true);
        }
        Matcher rel = RELATIVE_TIME_PATTERN.matcher(lower);
        if (rel.matches()) {
            String amountStr = rel.group(1);
            long amount = ("a".equals(amountStr) || "an".equals(amountStr)) ? 1L : Long.parseLong(amountStr);
            long unitSec = switch (rel.group(2)) {
                case "second" -> 1L;
                case "minute" -> 60L;
                case "hour" -> 3_600L;
                case "day" -> 86_400L;
                case "week" -> 7L * 86_400L;
                case "month" -> 30L * 86_400L;
                case "year" -> 365L * 86_400L;
                default -> 0L;
            };
            if (unitSec > 0) {
                return new ParsedRecentTime(fetchNowEpoch - (amount * unitSec), true);
            }
        }
        return null;
    }

    private ContestStudentResult evaluateContestFromRecentActivity(
            ContestSelection contest,
            RecentActivityFetch recent,
            String registerNumber,
            String studentName,
            String handle,
            RunSession session
    ) {
        long start = contest.startTimeSeconds();
        long end = contest.endTimeSeconds();
        String baseCode = contest.contestCode() == null ? "" : contest.contestCode().trim().toUpperCase(Locale.ROOT);

        boolean anyUncertainBoundary = false;
        boolean anySubmissionInWindow = false;
        Set<String> solvedProblems = new HashSet<>();

        for (RecentSubmission sub : recent.submissions()) {
            long ts = sub.epochSeconds();
            boolean nearBoundary = sub.isRelative() && (Math.abs(ts - start) <= RECENT_UNCERTAIN_MARGIN_SECONDS
                    || Math.abs(ts - end) <= RECENT_UNCERTAIN_MARGIN_SECONDS);
            boolean insideWindow = ts >= start && ts <= end;
            // Skip submissions clearly outside both the contest window and the relative boundary margin.
            if (!insideWindow && !nearBoundary) {
                continue;
            }

            boolean matchesSlug = !baseCode.isEmpty() && matchesContestCodeWithDivision(sub.contestSlug(), baseCode);
            Set<String> problemCodes = Set.of();
            if (matchesSlug) {
                problemCodes = loadContestProblemCodes(sub.contestSlug(), session);
            } else if (!baseCode.isEmpty()) {
                problemCodes = loadContestProblemCodes(baseCode, session);
            }

            boolean matchesContest = matchesSlug
                    ? (problemCodes.isEmpty() || problemCodes.contains(sub.problemCode()))
                    : (!problemCodes.isEmpty() && problemCodes.contains(sub.problemCode()));

            if (!matchesContest) {
                continue;
            }

            if (nearBoundary) {
                anyUncertainBoundary = true;
                continue;
            }

            anySubmissionInWindow = true;
            boolean fullAccepted = sub.accepted() && (sub.score() == null || sub.score() >= 100.0);
            if (fullAccepted) {
                solvedProblems.add(sub.problemCode());
            }
        }

        if (anyUncertainBoundary) {
            return null;
        }
        if (anySubmissionInWindow) {
            return new ContestStudentResult(
                    registerNumber, studentName, handle,
                    "Yes", String.valueOf(solvedProblems.size()),
                    "From CodeChef recent activity"
            );
        }

        boolean coveredContestStart = recent.reachedEndOfHistory()
                || recent.submissions().stream().anyMatch(s ->
                s.epochSeconds() > 0 && s.epochSeconds() < start
                        && !(s.isRelative() && Math.abs(s.epochSeconds() - start) <= RECENT_UNCERTAIN_MARGIN_SECONDS));

        if (coveredContestStart) {
            return new ContestStudentResult(
                    registerNumber, studentName, handle,
                    "No", "NA",
                    "From CodeChef recent activity"
            );
        }

        // Page cap hit before reaching contest start — fall back to profile method (never mark "No").
        return null;
    }

    private boolean matchesContestCodeWithDivision(String slug, String baseCode) {
        if (slug == null || slug.isEmpty() || baseCode == null || baseCode.isEmpty()) {
            return false;
        }
        if (slug.equals(baseCode)) {
            return true;
        }
        if (slug.startsWith(baseCode) && slug.length() == baseCode.length() + 1) {
            char suffix = slug.charAt(slug.length() - 1);
            return suffix == 'A' || suffix == 'B' || suffix == 'C' || suffix == 'D';
        }
        return false;
    }

    private Set<String> loadContestProblemCodes(String contestCode, RunSession session) {
        String key = contestCode.trim().toUpperCase(Locale.ROOT);
        Set<String> cached = session.getCachedProblemCodes(key);
        if (cached != null) {
            return cached;
        }
        try {
            String url = baseUrl() + "/api/contests/" + URLEncoder.encode(key, StandardCharsets.UTF_8);
            DecodedResponse response = sendGetWithRetry(url, "application/json", session);
            if (response.statusCode() != 200 || response.body() == null || response.body().isBlank()) {
                session.putCachedProblemCodes(key, Set.of());
                return Set.of();
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode problems = root.path("problems");
            if (!problems.isObject() || problems.isEmpty()) {
                session.putCachedProblemCodes(key, Set.of());
                return Set.of();
            }
            Set<String> codes = new HashSet<>();
            problems.fieldNames().forEachRemaining(name -> codes.add(name.trim().toUpperCase(Locale.ROOT)));
            Set<String> immutable = Set.copyOf(codes);
            session.putCachedProblemCodes(key, immutable);
            return immutable;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Set.of();
        } catch (Exception ignored) {
            session.putCachedProblemCodes(key, Set.of());
            return Set.of();
        }
    }

    private ProfileFetchOutcome fetchProfileHtml(String handle, RunSession session)
            throws IOException, InterruptedException {
        String cacheKey = handle.toLowerCase(Locale.ROOT);
        ProfileFetchResult cached = session.getCachedProfile(cacheKey);
        if (cached != null) {
            session.recordCacheHit();
            return new ProfileFetchOutcome(cached, true, 0L, 0L, 0L);
        }

        String encoded = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        String url = baseUrl() + "/users/" + encoded;

        DecodedResponse response = sendGetWithRetry(url, "text/html,application/xhtml+xml", session);
        int status = response.statusCode();
        String body = response.body() != null ? response.body() : "";

        String finalPath = response.finalUri() != null && response.finalUri().getPath() != null
                ? response.finalUri().getPath()
                : "";
        boolean redirectedAwayFromProfile = !finalPath.isEmpty() && !finalPath.startsWith("/users/");

        ProfileFetchResult result;
        if (status == 404 || body.contains("The username specified does not exist")
                || (status >= 200 && status < 300 && redirectedAwayFromProfile && !isBotChallenge(body))) {
            result = new ProfileFetchResult(false, "", "Username not found on CodeChef", CellStatus.INVALID_USER);
        } else if (status == 403 || status == 429 || isBotChallenge(body)) {
            result = new ProfileFetchResult(false, "", BLOCKED_REASON, CellStatus.BLOCKED);
        } else if (status >= 400) {
            result = new ProfileFetchResult(false, "", "CodeChef returned HTTP " + status, CellStatus.TEMP_ERROR);
        } else {
            result = new ProfileFetchResult(true, body, "", CellStatus.SUCCESS);
        }

        session.putCachedProfile(cacheKey, result);
        return new ProfileFetchOutcome(result, false, response.waitMs(), response.networkMs(), response.retryBackoffMs());
    }

    private DecodedResponse sendGetWithRetry(String url, String acceptHeader, RunSession session)
            throws IOException, InterruptedException {
        long waitMs = 0L;
        long totalNetworkMs = 0L;
        long totalRetryBackoffMs = 0L;

        IOException lastIo = null;
        int maxRetries = rateLimiter.getMaxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            if (attempt == 0) {
                long scheduledDelayMs = session.pacer().nextTargetDelayMs();
                waitMs = sleepUntilNextSlotFromStart(scheduledDelayMs);
                session.recordWaitMs(waitMs);
                session.recordDelaySample(scheduledDelayMs);
            }

            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", HONEST_USER_AGENT)
                    .header("Accept", acceptHeader)
                    .header("Accept-Encoding", "gzip")
                    .GET()
                    .build();

            long netStart = System.currentTimeMillis();
            HttpResponse<byte[]> response;
            rateLimiter.acquire();
            try {
                // Mark request START time right before sending so network & parsing time overlap the next pacing slot.
                lastRequestStartEpochMs = System.currentTimeMillis();
                session.recordHttpRequest();
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException ex) {
                long netElapsed = System.currentTimeMillis() - netStart;
                totalNetworkMs += netElapsed;
                session.recordNetworkMs(netElapsed);
                lastIo = ex;
                if (attempt < maxRetries) {
                    rateLimiter.sleepRetryBackoff(attempt + 1);
                    continue;
                }
                throw lastIo;
            } finally {
                rateLimiter.release();
            }

            long netElapsed = System.currentTimeMillis() - netStart;
            totalNetworkMs += netElapsed;
            session.recordNetworkMs(netElapsed);

            int code = response.statusCode();
            String body = decodeResponseBody(response);
            boolean blocked = code == 403 || code == 429 || isBotChallenge(body);
            boolean transientErr = code == 502 || code == 503 || code == 504;

            if (blocked) {
                rateLimiter.recordRateLimit(attempt);
                session.pacer().onBlocked();
                session.recordBlock();
            } else if (code >= 200 && code < 300) {
                session.pacer().onSuccess();
            }

            if ((blocked || transientErr) && attempt < maxRetries) {
                long backoffWait = computeRetryWaitMs(attempt, response);
                if (backoffWait > 0) {
                    Thread.sleep(backoffWait);
                    totalRetryBackoffMs += backoffWait;
                    session.recordRetryBackoffMs(backoffWait);
                }
                continue;
            }
            return new DecodedResponse(code, body, response.uri(), waitMs, totalNetworkMs, totalRetryBackoffMs);
        }
        throw lastIo != null ? lastIo : new IOException("CodeChef request failed");
    }

    /**
     * Sleeps only until (previousRequestStart + targetDelayMs), so network and parsing time do not stack
     * on top of the pacing delay. Strictly one request runs at a time inside requestSerialLock.
     */
    private long sleepUntilNextSlotFromStart(long targetDelayMs) throws InterruptedException {
        if (targetDelayMs <= 0 || lastRequestStartEpochMs <= 0) {
            return 0L;
        }
        long now = System.currentTimeMillis();
        long nextAllowedEpochMs = lastRequestStartEpochMs + targetDelayMs;
        long remainingMs = nextAllowedEpochMs - now;
        if (remainingMs <= 0) {
            return 0L;
        }
        Thread.sleep(remainingMs);
        return remainingMs;
    }

    private String decodeResponseBody(HttpResponse<byte[]> response) throws IOException {
        byte[] raw = response.body();
        if (raw == null || raw.length == 0) {
            return "";
        }
        String encoding = response.headers().firstValue("Content-Encoding").orElse("");
        if (encoding.toLowerCase(Locale.ROOT).contains("gzip")) {
            try (InputStream gis = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                return new String(gis.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private long computeRetryWaitMs(int failedAttempt, HttpResponse<?> response) {
        long backoffMs = backoffForAttempt(failedAttempt);
        long retryAfterMs = Math.min(
                MAX_HONORED_RETRY_AFTER_MS,
                parseRetryAfterMs(response.headers().firstValue("Retry-After").orElse(""))
        );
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

    private void logStudentTiming(String handle, ProfileFetchOutcome fetch, long parseMs) {
        log.debug(
                "CodeChef handle={} cached={} waitMs={} networkMs={} retryBackoffMs={} parseMs={} status={}",
                handle, fetch.fromCache(), fetch.waitMs(), fetch.networkMs(),
                fetch.retryBackoffMs(), parseMs, fetch.result().statusType()
        );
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

    private String baseUrl() {
        String raw = properties.getCodechefBaseUrl();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    /**
     * Adaptive request-start delay controller for a single CodeChef run.
     * Speeds up by speedupFactor after speedupStreak consecutive successes (down to minDelayMs).
     * On any 429/403/Cloudflare block: doubles delay (up to maxDelayMs) and permanently disables speed-ups for the run.
     */
    public static final class AdaptivePacer {
        private final long minDelayMs;
        private final long maxDelayMs;
        private final long jitterMs;
        private final int speedupStreak;
        private final double speedupFactor;

        private long currentBaseDelayMs;
        private int consecutiveSuccesses = 0;
        private boolean blockedInRun = false;

        public AdaptivePacer(
                long startDelayMs,
                long jitterMs,
                long minDelayMs,
                long maxDelayMs,
                int speedupStreak,
                double speedupFactor
        ) {
            this.currentBaseDelayMs = Math.max(0L, startDelayMs);
            this.jitterMs = Math.max(0L, jitterMs);
            this.minDelayMs = Math.max(0L, minDelayMs);
            this.maxDelayMs = Math.max(this.minDelayMs, maxDelayMs);
            this.speedupStreak = Math.max(1, speedupStreak);
            this.speedupFactor = (speedupFactor > 0.0 && speedupFactor < 1.0) ? speedupFactor : 0.9;
        }

        public synchronized long nextTargetDelayMs() {
            if (currentBaseDelayMs <= 0) {
                return 0L;
            }
            long jitter = jitterMs > 0 ? ThreadLocalRandom.current().nextLong(0L, jitterMs + 1L) : 0L;
            return currentBaseDelayMs + jitter;
        }

        public synchronized void onSuccess() {
            if (blockedInRun || currentBaseDelayMs <= 0) {
                return;
            }
            consecutiveSuccesses++;
            if (consecutiveSuccesses >= speedupStreak) {
                consecutiveSuccesses = 0;
                long reduced = Math.round(currentBaseDelayMs * speedupFactor);
                currentBaseDelayMs = Math.max(minDelayMs, reduced);
            }
        }

        public synchronized void onBlocked() {
            blockedInRun = true;
            consecutiveSuccesses = 0;
            if (currentBaseDelayMs <= 0) {
                return;
            }
            long doubled = currentBaseDelayMs >= maxDelayMs / 2 ? maxDelayMs : currentBaseDelayMs * 2L;
            currentBaseDelayMs = Math.min(maxDelayMs, Math.max(minDelayMs, doubled));
        }

        public synchronized long getCurrentBaseDelayMs() {
            return currentBaseDelayMs;
        }

        public synchronized boolean isBlockedInRun() {
            return blockedInRun;
        }
    }

    /**
     * Per-run state: adaptive pacing, case-insensitive profile cache, circuit breaker, timing totals, and live ETA.
     */
    public static final class RunSession {
        private final AdaptivePacer pacer;
        private final Map<String, ProfileFetchResult> profileCache;
        private final Map<String, Set<String>> problemCodesCache = new HashMap<>();
        private final Set<String> publishedContestKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final int circuitBreakerLimit;
        private final long startedAtMs = System.currentTimeMillis();
        private volatile boolean recentActivityBlocked = false;

        private final AtomicLong totalWaitMs = new AtomicLong();
        private final AtomicLong totalNetworkMs = new AtomicLong();
        private final AtomicLong totalRetryBackoffMs = new AtomicLong();
        private final AtomicLong totalParseMs = new AtomicLong();
        private final AtomicLong totalDelayScheduledMs = new AtomicLong();
        private final AtomicInteger delaySamples = new AtomicInteger();
        private final AtomicInteger httpRequests = new AtomicInteger();
        private final AtomicInteger cacheHits = new AtomicInteger();
        private final AtomicInteger blocks = new AtomicInteger();
        private final AtomicInteger consecutiveBlockedStudents = new AtomicInteger();
        private volatile boolean circuitTripped = false;

        RunSession(
                long startDelayMs,
                long jitterMs,
                long minDelayMs,
                long maxDelayMs,
                int speedupStreak,
                double speedupFactor,
                int circuitBreakerLimit,
                Map<String, ProfileFetchResult> externalCache
        ) {
            this.pacer = new AdaptivePacer(startDelayMs, jitterMs, minDelayMs, maxDelayMs, speedupStreak, speedupFactor);
            this.profileCache = externalCache != null ? externalCache : new HashMap<>();
            this.circuitBreakerLimit = Math.max(1, circuitBreakerLimit);
        }

        public AdaptivePacer pacer() {
            return pacer;
        }

        ProfileFetchResult getCachedProfile(String lowerKey) {
            synchronized (profileCache) {
                return profileCache.get(lowerKey);
            }
        }

        void putCachedProfile(String lowerKey, ProfileFetchResult result) {
            synchronized (profileCache) {
                profileCache.put(lowerKey, result);
            }
        }

        Set<String> getCachedProblemCodes(String upperContestCode) {
            synchronized (problemCodesCache) {
                return problemCodesCache.get(upperContestCode);
            }
        }

        void putCachedProblemCodes(String upperContestCode, Set<String> codes) {
            synchronized (problemCodesCache) {
                problemCodesCache.put(upperContestCode, codes);
            }
        }

        boolean isRecentActivityBlocked() {
            return recentActivityBlocked;
        }

        void markRecentActivityBlocked() {
            this.recentActivityBlocked = true;
        }

        boolean isContestPublished(String contestKey) {
            return contestKey != null && publishedContestKeys.contains(contestKey);
        }

        void markContestPublished(String contestKey) {
            if (contestKey != null && !contestKey.isBlank()) {
                publishedContestKeys.add(contestKey);
            }
        }

        void recordWaitMs(long ms) {
            totalWaitMs.addAndGet(ms);
        }

        void recordNetworkMs(long ms) {
            totalNetworkMs.addAndGet(ms);
        }

        void recordRetryBackoffMs(long ms) {
            totalRetryBackoffMs.addAndGet(ms);
        }

        void recordParseMs(long ms) {
            totalParseMs.addAndGet(ms);
        }

        void recordDelaySample(long ms) {
            totalDelayScheduledMs.addAndGet(ms);
            delaySamples.incrementAndGet();
        }

        void recordHttpRequest() {
            httpRequests.incrementAndGet();
        }

        void recordCacheHit() {
            cacheHits.incrementAndGet();
        }

        void recordBlock() {
            blocks.incrementAndGet();
        }

        /**
         * Updates the consecutive-blocked-students circuit breaker.
         * Returns true once circuitBreakerLimit (default 4) students in a row remain BLOCKED after retries.
         */
        public boolean recordStudentOutcome(boolean studentStillBlocked) {
            if (studentStillBlocked) {
                if (consecutiveBlockedStudents.incrementAndGet() >= circuitBreakerLimit) {
                    circuitTripped = true;
                }
            } else {
                consecutiveBlockedStudents.set(0);
            }
            return circuitTripped;
        }

        public boolean isCircuitTripped() {
            return circuitTripped;
        }

        /**
         * Live ETA in whole seconds computed from remaining students, current adaptive delay, and average request time.
         */
        public int estimateEtaSeconds(int remainingStudents) {
            if (remainingStudents <= 0 || circuitTripped) {
                return 0;
            }
            int reqs = httpRequests.get();
            long currentDelay = pacer.getCurrentBaseDelayMs();
            long avgObservedMs = reqs > 0
                    ? (totalNetworkMs.get() + totalWaitMs.get() + totalRetryBackoffMs.get()) / reqs
                    : currentDelay;
            long perStudentMs = Math.max(currentDelay, avgObservedMs);
            if (perStudentMs <= 0) {
                return 0;
            }
            return (int) Math.ceil((remainingStudents * (double) perStudentMs) / 1000.0);
        }

        public RunMetrics snapshotMetrics() {
            long elapsedMs = System.currentTimeMillis() - startedAtMs;
            int samples = delaySamples.get();
            long avgDelayMs = samples > 0 ? totalDelayScheduledMs.get() / samples : pacer.getCurrentBaseDelayMs();
            return new RunMetrics(
                    elapsedMs,
                    totalWaitMs.get(),
                    totalNetworkMs.get(),
                    totalRetryBackoffMs.get(),
                    totalParseMs.get(),
                    httpRequests.get(),
                    cacheHits.get(),
                    blocks.get(),
                    avgDelayMs,
                    pacer.getCurrentBaseDelayMs(),
                    circuitTripped
            );
        }

        public void logSummary(String modeLabel, int totalStudents) {
            RunMetrics m = snapshotMetrics();
            log.info(
                    "CodeChef {} complete: students={} requests={} cacheHits={} blocks={} circuitTripped={} totalMs={} waitMs={} networkMs={} retryBackoffMs={} parseMs={} avgDelayMs={} endDelayMs={}",
                    modeLabel, totalStudents, m.httpRequests(), m.cacheHits(), m.blocks(), m.circuitTripped(),
                    m.totalMs(), m.waitMs(), m.networkMs(), m.retryBackoffMs(), m.parseMs(),
                    m.avgDelayMs(), m.endDelayMs()
            );
        }
    }

    public record RunMetrics(
            long totalMs,
            long waitMs,
            long networkMs,
            long retryBackoffMs,
            long parseMs,
            int httpRequests,
            int cacheHits,
            int blocks,
            long avgDelayMs,
            long endDelayMs,
            boolean circuitTripped
    ) {
    }

    public record ProfileFetchResult(boolean found, String html, String errorReason, CellStatus statusType) {
    }

    private record ProfileFetchOutcome(
            ProfileFetchResult result,
            boolean fromCache,
            long waitMs,
            long networkMs,
            long retryBackoffMs
    ) {
    }

    private record DecodedResponse(
            int statusCode,
            String body,
            URI finalUri,
            long waitMs,
            long networkMs,
            long retryBackoffMs
    ) {
    }

    private record RatingEntry(String code, String name) {
    }

    record ParsedProfile(
            boolean validProfile,
            Integer currentRating,
            Integer totalSolved,
            List<RatingEntry> ratingEntries,
            Map<String, Integer> solvedByContest
    ) {
    }

    private record RecentSubmission(
            long epochSeconds,
            boolean isRelative,
            String contestSlug,
            String problemCode,
            boolean accepted,
            Double score
    ) {
    }

    private record ParsedRecentTime(long epochSeconds, boolean isRelative) {
    }

    private record RecentActivityFetch(
            List<RecentSubmission> submissions,
            boolean reachedOlderThanStart,
            boolean reachedEndOfHistory,
            boolean blocked,
            boolean invalidUser
    ) {
    }
}
