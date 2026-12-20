package com.cptracker.service.client;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.LeetCodeContest;
import com.cptracker.model.StudentPlatformStats;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Queries LeetCode's public GraphQL API for IST contests, contest history with recent-submission fallback, and stats.
 */
@Service
public class LeetCodeClient {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter IST_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm a 'IST'", Locale.ENGLISH);
    private static final Pattern VALID_USERNAME = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final int RECENT_LIMIT = 20;
    private static final int MAX_RETRIES = 2;

    private static final String ALL_CONTESTS_QUERY = """
            query {
              allContests {
                title
                titleSlug
                startTime
                duration
              }
            }
            """;

    private static final String CONTEST_DETAIL_QUERY = """
            query getContestDetail($titleSlug: String!) {
              contest(titleSlug: $titleSlug) {
                title
                startTime
                duration
                questions {
                  titleSlug
                }
              }
            }
            """;

    private static final String USER_CONTEST_AND_RECENT_QUERY = """
            query getUserContestAndRecent($username: String!) {
              matchedUser(username: $username) {
                username
              }
              userContestRankingHistory(username: $username) {
                attended
                problemsSolved
                contest {
                  title
                  startTime
                }
              }
              recentSubmissionList(username: $username, limit: 20) {
                titleSlug
                timestamp
                statusDisplay
              }
              recentAcSubmissionList(username: $username, limit: 20) {
                titleSlug
                timestamp
              }
            }
            """;

    private static final String USER_PROFILE_STATS_QUERY = """
            query getUserProfileStats($username: String!) {
              matchedUser(username: $username) {
                username
                submitStatsGlobal {
                  acSubmissionNum {
                    difficulty
                    count
                  }
                }
              }
              userContestRanking(username: $username) {
                rating
                attendedContestsCount
              }
            }
            """;

    private final TrackerProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final Object rateLock = new Object();
    private long lastRequestEpochMs = 0L;

    private final Object cacheLock = new Object();
    private List<LeetCodeContest> cachedContests = List.of();
    private Instant contestsCachedAt = Instant.EPOCH;
    private final Map<String, ContestDetail> contestDetailCache = new ConcurrentHashMap<>();

    public LeetCodeClient(TrackerProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Returns all started/finished LeetCode contests whose start time falls on the given IST date.
     */
    public List<LeetCodeContest> getContestsOnIstDate(LocalDate istDate) {
        List<LeetCodeContest> all = loadAllContests();
        long nowEpoch = Instant.now().getEpochSecond();
        List<LeetCodeContest> matching = new ArrayList<>();

        for (LeetCodeContest contest : all) {
            if (contest.startTimeSeconds() <= 0 || contest.startTimeSeconds() > nowEpoch) {
                continue;
            }
            LocalDate contestDate = Instant.ofEpochSecond(contest.startTimeSeconds())
                    .atZone(IST)
                    .toLocalDate();
            if (istDate.equals(contestDate)) {
                matching.add(contest);
            }
        }

        matching.sort(Comparator.comparingLong(LeetCodeContest::startTimeSeconds));
        return matching;
    }

    /**
     * Fetches a contest's real startTime, duration, and problem titleSlugs from LeetCode GraphQL.
     */
    public ContestDetail fetchContestDetail(String titleSlug) {
        if (titleSlug == null || titleSlug.isBlank()) {
            return null;
        }
        String slug = titleSlug.trim();
        if (properties.getLeetcodeContestCacheMinutes() > 0) {
            ContestDetail cached = contestDetailCache.get(slug);
            if (cached != null) {
                return cached;
            }
        }

        try {
            JsonNode root = postGraphQlWithRetry(CONTEST_DETAIL_QUERY, Map.of("titleSlug", slug));
            JsonNode contestNode = root.path("data").path("contest");
            if (contestNode.isMissingNode() || contestNode.isNull()) {
                return null;
            }

            String title = contestNode.path("title").asText("");
            long startTime = contestNode.path("startTime").asLong(0);
            long duration = contestNode.path("duration").asLong(0);
            JsonNode questions = contestNode.path("questions");
            if (startTime <= 0 || duration <= 0 || !questions.isArray() || questions.isEmpty()) {
                return null;
            }

            Set<String> problemSlugs = new HashSet<>();
            for (JsonNode q : questions) {
                String qSlug = q.path("titleSlug").asText("").trim();
                if (!qSlug.isEmpty()) {
                    problemSlugs.add(qSlug);
                }
            }
            if (problemSlugs.isEmpty()) {
                return null;
            }

            ContestDetail detail = new ContestDetail(title, slug, startTime, startTime + duration, Set.copyOf(problemSlugs));
            if (properties.getLeetcodeContestCacheMinutes() > 0) {
                contestDetailCache.put(slug, detail);
            }
            return detail;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Convenience wrapper returning just the student result.
     */
    public ContestStudentResult fetchContestResult(
            String contestTitle,
            long contestStartTimeSeconds,
            String registerNumber,
            String studentName,
            String rawUsername
    ) {
        return fetchContestCheck(null, contestTitle, contestStartTimeSeconds, registerNumber, studentName, rawUsername).result();
    }

    /**
     * Fetches one student's contest history and recent submissions once, evaluating all selected contests.
     */
    public Map<String, ContestCheckOutcome> fetchContestsForStudent(
            Map<String, ContestDetail> detailsByKey,
            List<ContestSelection> contests,
            String registerNumber,
            String studentName,
            String rawUsername
    ) {
        Map<String, ContestCheckOutcome> out = new LinkedHashMap<>();
        if (contests == null || contests.isEmpty()) {
            return out;
        }

        String username = rawUsername == null ? "" : rawUsername.trim();
        if (username.isEmpty()) {
            ContestCheckOutcome err = errorOutcome(
                    registerNumber, studentName, "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing LeetCode username"
            );
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), err);
            }
            return out;
        }
        if (!VALID_USERNAME.matcher(username).matches()) {
            ContestCheckOutcome err = errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid LeetCode username format"
            );
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), err);
            }
            return out;
        }

        try {
            JsonNode root = postGraphQlWithRetry(USER_CONTEST_AND_RECENT_QUERY, Map.of("username", username));
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                ContestCheckOutcome err = errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INCOMPLETE, "Incomplete API response", "Incomplete response from LeetCode"
                );
                for (ContestSelection c : contests) {
                    out.put(c.contestKey(), err);
                }
                return out;
            }

            JsonNode matchedUser = data.path("matchedUser");
            if (matchedUser.isMissingNode() || matchedUser.isNull()) {
                ContestCheckOutcome err = errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INVALID_USER, "Check username in Excel", "Username not found on LeetCode"
                );
                for (ContestSelection c : contests) {
                    out.put(c.contestKey(), err);
                }
                return out;
            }

            JsonNode history = data.path("userContestRankingHistory");
            if (!history.isArray()) {
                ContestCheckOutcome err = errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INCOMPLETE, "Contest history unavailable", "Contest history unavailable"
                );
                for (ContestSelection c : contests) {
                    out.put(c.contestKey(), err);
                }
                return out;
            }

            JsonNode recentSubmissions = data.path("recentSubmissionList");
            JsonNode recentAcSubmissions = data.path("recentAcSubmissionList");
            long nowEpoch = Instant.now().getEpochSecond();

            for (ContestSelection c : contests) {
                ContestDetail detail = detailsByKey != null ? detailsByKey.get(c.contestKey()) : null;
                ContestCheckOutcome outcome = evaluateContestFromUserPayload(
                        detail, c.displayTitle(), c.startTimeSeconds(), c.endTimeSeconds(), nowEpoch,
                        registerNumber, studentName, username, history, recentSubmissions, recentAcSubmissions
                );
                out.put(c.contestKey(), outcome);
            }
            return out;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            ContestCheckOutcome err = errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Fetch interrupted"
            );
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), err);
            }
            return out;
        } catch (HttpBlockedException ex) {
            ContestCheckOutcome err = errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.BLOCKED, "Rate limit — use Retry failed only", ex.getMessage()
            );
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), err);
            }
            return out;
        } catch (Exception ex) {
            ContestCheckOutcome err = errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Failed to fetch from LeetCode"
            );
            for (ContestSelection c : contests) {
                out.put(c.contestKey(), err);
            }
            return out;
        }
    }

    private ContestCheckOutcome evaluateContestFromUserPayload(
            ContestDetail contestDetail,
            String contestTitle,
            long contestStartTimeSeconds,
            long contestEndTimeSeconds,
            long nowEpoch,
            String registerNumber,
            String studentName,
            String username,
            JsonNode history,
            JsonNode recentSubmissions,
            JsonNode recentAcSubmissions
    ) {
        long effectiveStart = contestDetail != null ? contestDetail.startTimeSeconds() : contestStartTimeSeconds;
        long effectiveEnd = contestDetail != null ? contestDetail.endTimeSeconds() : contestEndTimeSeconds;
        String targetTitle = normalizeTitle(contestTitle);
        boolean hasLaterHistory = false;

        for (JsonNode entry : history) {
            JsonNode contest = entry.path("contest");
            String entryTitle = normalizeTitle(contest.path("title").asText(""));
            long entryStart = contest.path("startTime").asLong(-1);

            boolean matchesTitle = !targetTitle.isEmpty() && targetTitle.equals(entryTitle);
            boolean matchesStart = effectiveStart > 0 && entryStart == effectiveStart;

            if (matchesTitle || matchesStart) {
                boolean attended = entry.path("attended").asBoolean(false);
                if (attended) {
                    int solved = entry.path("problemsSolved").asInt(-1);
                    if (solved < 0) {
                        return errorOutcome(
                                registerNumber, studentName, username,
                                CellStatus.INCOMPLETE, "Incomplete contest entry", "Incomplete solved count"
                        );
                    }
                    return new ContestCheckOutcome(
                            new ContestStudentResult(
                                    registerNumber, studentName, username,
                                    "Yes", String.valueOf(solved), "Verified from LeetCode contest history"
                            ),
                            true, true, false
                    );
                }
                return new ContestCheckOutcome(
                        new ContestStudentResult(
                                registerNumber, studentName, username,
                                "No", "NA", "Verified from LeetCode contest history"
                        ),
                        true, true, false
                );
            }

            if (effectiveStart > 0 && entryStart > effectiveStart) {
                hasLaterHistory = true;
            }
        }

        if (hasLaterHistory) {
            return new ContestCheckOutcome(
                    new ContestStudentResult(
                            registerNumber, studentName, username,
                            "No", "NA", "Did not attend contest"
                    ),
                    false, true, false
            );
        }

        // Only run recent-submission fallback after the contest has ended.
        if (effectiveEnd > 0 && nowEpoch < effectiveEnd) {
            return new ContestCheckOutcome(
                    new ContestStudentResult(
                            registerNumber, studentName, username,
                            "Incomplete", "Incomplete", CellStatus.INCOMPLETE,
                            "Contest not ended yet",
                            "Fallback runs only after the contest ends"
                    ),
                    false, false, false
            );
        }

        ContestStudentResult fallbackResult = evaluateRecentFallback(
                contestDetail, registerNumber, studentName, username,
                recentSubmissions, recentAcSubmissions
        );
        return new ContestCheckOutcome(fallbackResult, false, false, true);
    }

    /**
     * Checks userContestRankingHistory first; uses recent submission fallback only if the contest is not visible there yet.
     */
    public ContestCheckOutcome fetchContestCheck(
            ContestDetail contestDetail,
            String contestTitle,
            long contestStartTimeSeconds,
            String registerNumber,
            String studentName,
            String rawUsername
    ) {
        String username = rawUsername == null ? "" : rawUsername.trim();
        if (username.isEmpty()) {
            return errorOutcome(
                    registerNumber, studentName, "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing LeetCode username"
            );
        }
        if (!VALID_USERNAME.matcher(username).matches()) {
            return errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid LeetCode username format"
            );
        }

        try {
            JsonNode root = postGraphQlWithRetry(USER_CONTEST_AND_RECENT_QUERY, Map.of("username", username));
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                return errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INCOMPLETE, "Incomplete API response", "Incomplete response from LeetCode"
                );
            }

            JsonNode matchedUser = data.path("matchedUser");
            if (matchedUser.isMissingNode() || matchedUser.isNull()) {
                return errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INVALID_USER, "Check username in Excel", "Username not found on LeetCode"
                );
            }

            JsonNode history = data.path("userContestRankingHistory");
            if (!history.isArray()) {
                return errorOutcome(
                        registerNumber, studentName, username,
                        CellStatus.INCOMPLETE, "Contest history unavailable", "Contest history unavailable"
                );
            }

            long effectiveStart = contestDetail != null ? contestDetail.startTimeSeconds() : contestStartTimeSeconds;
            String targetTitle = normalizeTitle(contestTitle);
            boolean hasLaterHistory = false;

            for (JsonNode entry : history) {
                JsonNode contest = entry.path("contest");
                String entryTitle = normalizeTitle(contest.path("title").asText(""));
                long entryStart = contest.path("startTime").asLong(-1);

                boolean matchesTitle = !targetTitle.isEmpty() && targetTitle.equals(entryTitle);
                boolean matchesStart = effectiveStart > 0 && entryStart == effectiveStart;

                if (matchesTitle || matchesStart) {
                    boolean attended = entry.path("attended").asBoolean(false);
                    if (attended) {
                        int solved = entry.path("problemsSolved").asInt(-1);
                        if (solved < 0) {
                            return errorOutcome(
                                    registerNumber, studentName, username,
                                    CellStatus.INCOMPLETE, "Incomplete contest entry", "Incomplete solved count"
                            );
                        }
                        return new ContestCheckOutcome(
                                new ContestStudentResult(
                                        registerNumber, studentName, username,
                                        "Yes", String.valueOf(solved), "Verified from LeetCode contest history"
                                ),
                                true, true, false
                        );
                    }
                    return new ContestCheckOutcome(
                            new ContestStudentResult(
                                    registerNumber, studentName, username,
                                    "No", "NA", "Verified from LeetCode contest history"
                            ),
                            true, true, false
                    );
                }

                if (effectiveStart > 0 && entryStart > effectiveStart) {
                    hasLaterHistory = true;
                }
            }

            // If user already has later contests in history, this older contest is already finalized and they skipped it.
            if (hasLaterHistory) {
                return new ContestCheckOutcome(
                        new ContestStudentResult(
                                registerNumber, studentName, username,
                                "No", "NA", "Did not attend contest"
                        ),
                        false, true, false
                );
            }

            // Fallback: contest is not visible in userContestRankingHistory yet.
            ContestStudentResult fallbackResult = evaluateRecentFallback(
                    contestDetail, registerNumber, studentName, username,
                    data.path("recentSubmissionList"),
                    data.path("recentAcSubmissionList")
            );
            return new ContestCheckOutcome(fallbackResult, false, false, true);

        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Fetch interrupted"
            );
        } catch (HttpBlockedException ex) {
            return errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.BLOCKED, "Rate limit — use Retry failed only", ex.getMessage()
            );
        } catch (Exception ex) {
            return errorOutcome(
                    registerNumber, studentName, username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Failed to fetch from LeetCode"
            );
        }
    }

    private ContestStudentResult evaluateRecentFallback(
            ContestDetail detail,
            String registerNumber,
            String studentName,
            String username,
            JsonNode recentSubmissions,
            JsonNode recentAcSubmissions
    ) {
        if (detail == null || detail.problemSlugs().isEmpty()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, username,
                    CellStatus.INCOMPLETE, "Contest metadata unavailable", "Contest metadata unavailable for fallback"
            );
        }
        if (!recentSubmissions.isArray() || !recentAcSubmissions.isArray()) {
            return ContestStudentResult.error(
                    registerNumber, studentName, username,
                    CellStatus.INCOMPLETE, "Incomplete submission history", "Incomplete recent submissions from LeetCode"
            );
        }

        long start = detail.startTimeSeconds();
        long end = detail.endTimeSeconds();
        Set<String> contestProblems = detail.problemSlugs();

        boolean anyContestSubmission = false;
        Set<String> acceptedContestProblems = new HashSet<>();

        long oldestSubTs = Long.MAX_VALUE;
        for (JsonNode sub : recentSubmissions) {
            long ts = parseTimestamp(sub.path("timestamp").asText(""));
            if (ts <= 0) {
                continue;
            }
            oldestSubTs = Math.min(oldestSubTs, ts);
            String slug = sub.path("titleSlug").asText("").trim();
            if (ts >= start && ts <= end && contestProblems.contains(slug)) {
                anyContestSubmission = true;
                if ("Accepted".equalsIgnoreCase(sub.path("statusDisplay").asText(""))) {
                    acceptedContestProblems.add(slug);
                }
            }
        }

        long oldestAcTs = Long.MAX_VALUE;
        for (JsonNode ac : recentAcSubmissions) {
            long ts = parseTimestamp(ac.path("timestamp").asText(""));
            if (ts <= 0) {
                continue;
            }
            oldestAcTs = Math.min(oldestAcTs, ts);
            String slug = ac.path("titleSlug").asText("").trim();
            if (ts >= start && ts <= end && contestProblems.contains(slug)) {
                anyContestSubmission = true;
                acceptedContestProblems.add(slug);
            }
        }

        boolean recentSubCoversStart = recentSubmissions.size() < RECENT_LIMIT || oldestSubTs <= start;
        boolean recentAcCoversStart = recentAcSubmissions.size() < RECENT_LIMIT || oldestAcTs <= start;

        if (anyContestSubmission) {
            boolean allProblemsConfirmed = acceptedContestProblems.size() == contestProblems.size();
            if (recentSubCoversStart || recentAcCoversStart || allProblemsConfirmed) {
                return new ContestStudentResult(
                        registerNumber, studentName, username,
                        "Yes", String.valueOf(acceptedContestProblems.size()),
                        "From recent contest submissions"
                );
            }
            return new ContestStudentResult(
                    registerNumber, studentName, username,
                    "Yes", "Incomplete", CellStatus.INCOMPLETE, "LeetCode 20-submission limit",
                    "Attended confirmed, recent submission list cut off before contest start"
            );
        }

        if (recentSubCoversStart) {
            return new ContestStudentResult(
                    registerNumber, studentName, username,
                    "No", "0",
                    "No submission during contest"
            );
        }

        return new ContestStudentResult(
                registerNumber, studentName, username,
                "Incomplete", "Incomplete", CellStatus.INCOMPLETE, "LeetCode 20-submission limit",
                "Recent 20 submissions do not reach back to contest start"
        );
    }

    /**
     * Fetches one student's current contest rating and all-time solved problem count (used for ranking).
     */
    public StudentPlatformStats fetchProfileStats(
            String registerNumber,
            String studentName,
            String rawUsername
    ) {
        String username = rawUsername == null ? "" : rawUsername.trim();
        if (username.isEmpty()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "LeetCode", "",
                    CellStatus.INVALID_USER, "Check username in Excel", "Missing LeetCode username"
            );
        }
        if (!VALID_USERNAME.matcher(username).matches()) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "LeetCode", username,
                    CellStatus.INVALID_USER, "Check username in Excel", "Invalid LeetCode username format"
            );
        }

        try {
            JsonNode root = postGraphQlWithRetry(USER_PROFILE_STATS_QUERY, Map.of("username", username));
            JsonNode data = root.path("data");
            JsonNode matchedUser = data.path("matchedUser");
            if (matchedUser.isMissingNode() || matchedUser.isNull()) {
                return StudentPlatformStats.error(
                        registerNumber, studentName, "LeetCode", username,
                        CellStatus.INVALID_USER, "Check username in Excel", "Username not found on LeetCode"
                );
            }

            Integer totalSolved = null;
            JsonNode acList = matchedUser.path("submitStatsGlobal").path("acSubmissionNum");
            if (acList.isArray()) {
                for (JsonNode item : acList) {
                    if ("All".equalsIgnoreCase(item.path("difficulty").asText(""))) {
                        totalSolved = item.path("count").asInt(0);
                        break;
                    }
                }
            }
            if (totalSolved == null) {
                return StudentPlatformStats.error(
                        registerNumber, studentName, "LeetCode", username,
                        CellStatus.INCOMPLETE, "Incomplete solved stats", "Incomplete solved stats"
                );
            }

            JsonNode rankingNode = data.path("userContestRanking");
            Double rating = null;
            boolean hasRating = false;
            if (!rankingNode.isMissingNode() && !rankingNode.isNull()) {
                int attendedCount = rankingNode.path("attendedContestsCount").asInt(0);
                double rawRating = rankingNode.path("rating").asDouble(0.0);
                if (attendedCount > 0 && rawRating > 0.0) {
                    hasRating = true;
                    rating = rawRating;
                }
            }

            return new StudentPlatformStats(
                    registerNumber,
                    studentName,
                    "LeetCode",
                    username,
                    rating,
                    totalSolved,
                    hasRating,
                    false,
                    hasRating ? "OK" : "Unrated on LeetCode"
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return StudentPlatformStats.error(
                    registerNumber, studentName, "LeetCode", username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Fetch interrupted"
            );
        } catch (HttpBlockedException ex) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "LeetCode", username,
                    CellStatus.BLOCKED, "Rate limit — use Retry failed only", ex.getMessage()
            );
        } catch (Exception ex) {
            return StudentPlatformStats.error(
                    registerNumber, studentName, "LeetCode", username,
                    CellStatus.TEMP_ERROR, "Temporary failure — use Retry failed only", "Failed to fetch from LeetCode"
            );
        }
    }

    private ContestCheckOutcome errorOutcome(
            String regNo,
            String name,
            String username,
            CellStatus statusType,
            String hint,
            String note
    ) {
        return new ContestCheckOutcome(
                ContestStudentResult.error(regNo, name, username, statusType, hint, note),
                false, false, false
        );
    }

    private long parseTimestamp(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    private List<LeetCodeContest> loadAllContests() {
        int cacheMinutes = properties.getLeetcodeContestCacheMinutes();
        synchronized (cacheLock) {
            if (cacheMinutes > 0
                    && !cachedContests.isEmpty()
                    && Instant.now().isBefore(contestsCachedAt.plusSeconds(cacheMinutes * 60L))) {
                return cachedContests;
            }
        }

        try {
            JsonNode root = postGraphQlWithRetry(ALL_CONTESTS_QUERY, Map.of());
            JsonNode contestsNode = root.path("data").path("allContests");
            if (!contestsNode.isArray()) {
                throw new IllegalStateException("Unexpected response while loading LeetCode contests.");
            }

            List<LeetCodeContest> parsed = new ArrayList<>();
            for (JsonNode node : contestsNode) {
                String title = node.path("title").asText("");
                String slug = node.path("titleSlug").asText("");
                long startSec = node.path("startTime").asLong(0);
                long durationSec = node.path("duration").asLong(0);
                String startIst = startSec > 0
                        ? Instant.ofEpochSecond(startSec).atZone(IST).format(IST_TIME_FORMAT)
                        : "";
                parsed.add(new LeetCodeContest(slug, title, startSec, startIst, durationSec));
            }

            synchronized (cacheLock) {
                cachedContests = List.copyOf(parsed);
                contestsCachedAt = Instant.now();
            }
            return parsed;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while fetching LeetCode contests.");
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Could not reach LeetCode to load contests. Please try again shortly.");
        }
    }

    private final Object requestSerialLock = new Object();

    private JsonNode postGraphQlWithRetry(String query, Map<String, Object> variables)
            throws IOException, InterruptedException {
        synchronized (requestSerialLock) {
            String requestBody = objectMapper.writeValueAsString(Map.of(
                    "query", query,
                    "variables", variables
            ));

            IOException lastIo = null;
            for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
                respectRateLimit();
                if (attempt > 0) {
                    Thread.sleep(2_000L * attempt);
                }

                HttpRequest request = HttpRequest.newBuilder(URI.create(properties.getLeetcodeApiUrl()))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json")
                        .header("Origin", "https://leetcode.com")
                        .header("Referer", "https://leetcode.com/")
                        .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                        .build();

                try {
                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    int code = response.statusCode();
                    if (code == 403 || code == 429) {
                        lastIo = new HttpBlockedException("LeetCode blocked request (HTTP " + code + ")");
                        continue;
                    }
                    if (code == 502 || code == 503 || code == 504) {
                        lastIo = new IOException("Transient HTTP " + code);
                        continue;
                    }
                    if (code >= 400) {
                        throw new IOException("LeetCode HTTP " + code);
                    }
                    return objectMapper.readTree(response.body());
                } catch (IOException ex) {
                    lastIo = ex;
                }
            }
            throw lastIo != null ? lastIo : new IOException("LeetCode request failed");
        }
    }

    private static final class HttpBlockedException extends IOException {
        private HttpBlockedException(String message) {
            super(message);
        }
    }

    private void respectRateLimit() throws InterruptedException {
        long delayMs = properties.getLeetcodeRequestDelayMs();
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

    private String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        return title.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public record ContestDetail(
            String title,
            String titleSlug,
            long startTimeSeconds,
            long endTimeSeconds,
            Set<String> problemSlugs
    ) {
    }

    public record ContestCheckOutcome(
            ContestStudentResult result,
            boolean foundInHistory,
            boolean historyPublishedForContest,
            boolean usedFallback
    ) {
    }
}
