package com.cptracker;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.service.client.CodeChefClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the profile-first optimization for contests >=12h old and batch-level skip of /recent/user
 * once any student confirms the contest is published in profile history.
 */
class CodeChefPublishedFirstTests {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter RECENT_FMT =
            DateTimeFormatter.ofPattern("hh:mm a dd/MM/yy", Locale.ENGLISH);

    private static HttpServer server;
    private static CodeChefClient client;
    private static ContestSelection contest17h;
    private static ContestSelection contest3d;
    private static ContestSelection contest2h;
    private static String in17hWindow;
    private static String before17hWindow;
    private static String in2hWindow;
    private static String before2hWindow;

    private static final Map<String, AtomicInteger> recentHits = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> profileHits = new ConcurrentHashMap<>();

    @BeforeAll
    static void setUp() throws Exception {
        long now = Instant.now().getEpochSecond();

        long end17 = now - 17L * 3_600L;
        long start17 = end17 - 7_200L;
        in17hWindow = fmt(start17 + 1_800L);
        before17hWindow = fmt(start17 - 86_400L);
        contest17h = new ContestSelection("CodeChef", "START271", "Starters 271", "2026-12-30", start17, end17, "", "");

        long end3d = now - 3L * 86_400L;
        long start3d = end3d - 7_200L;
        contest3d = new ContestSelection("CodeChef", "START270", "Starters 270", "2026-12-28", start3d, end3d, "", "");

        long end2h = now - 2L * 3_600L;
        long start2h = end2h - 7_200L;
        in2hWindow = fmt(start2h + 1_800L);
        before2hWindow = fmt(start2h - 86_400L);
        contest2h = new ContestSelection("CodeChef", "START272", "Starters 272", "2026-12-31", start2h, end2h, "", "");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/contests/", ex -> send(ex, 200, "application/json", "{\"problems\":{\"REAL1\":{}}}"));

        server.createContext("/recent/user", ex -> {
            String q = ex.getRequestURI().getQuery();
            String handle = q.substring(q.indexOf("user_handle=") + "user_handle=".length()).split("&")[0];
            recentHits.computeIfAbsent(handle, k -> new AtomicInteger()).incrementAndGet();

            String rows = switch (handle) {
                case "u17_recent_yes" -> row(in17hWindow, "START271C", "REAL1", "(100)", "accepted");
                case "u17_recent_no" -> row(before17hWindow, "START269C", "OLD1", "(100)", "accepted");
                case "u2_recent_yes" -> row(in2hWindow, "START272C", "REAL1", "(100)", "accepted");
                case "u2_trigger_fallback_to_profile" -> row("3 hours ago", "START272C", "REAL1", "(100)", "accepted");
                default -> "";
            };
            String html = "<table><tr><th>Time</th></tr>" + rows + "</table>";
            String json = "{\"max_page\":1,\"content\":" + new ObjectMapper().writeValueAsString(html) + "}";
            send(ex, 200, "application/json", json);
        });

        server.createContext("/users/", ex -> {
            String handle = ex.getRequestURI().getPath().substring("/users/".length());
            profileHits.computeIfAbsent(handle, k -> new AtomicInteger()).incrementAndGet();

            if ("u_redirect_home".equals(handle)) {
                ex.getResponseHeaders().add("Location", "/");
                ex.sendResponseHeaders(302, -1);
                ex.close();
                return;
            }
            if ("u_missing_404".equals(handle)) {
                send(ex, 404, "text/html; charset=UTF-8", "The username specified does not exist.");
                return;
            }
            if ("u_blocked_403".equals(handle)) {
                send(ex, 403, "text/html; charset=UTF-8", "<html>_cf_chl_opt</html>");
                return;
            }
            if ("u_incomplete".equals(handle)) {
                send(ex, 200, "text/html; charset=UTF-8", "<html><body>empty</body></html>");
                return;
            }

            String html = switch (handle) {
                case "u17_pub_yes" -> profileHtml("START271C", "Starters 271 (Rated)", "REAL1");
                case "u3d_pub_yes" -> profileHtml("START270C", "Starters 270 (Rated)", "OLD1");
                case "u2_trigger_fallback_to_profile", "u2_after_pub_yes" ->
                        profileHtml("START272C", "Starters 272 (Rated)", "REAL1");
                default -> """
                        <html><body>
                          <div class="rating-number">1200</div>
                          <script>var all_rating = [];</script>
                          <section class="rating-data-section problems-solved"><h3>Total Problems Solved: 5</h3></section>
                        </body></html>
                        """;
            };
            send(ex, 200, "text/html; charset=UTF-8", html);
        });

        server.createContext("/", ex -> send(ex, 200, "text/html; charset=UTF-8",
                "<html><head><title>CodeChef - Learn and Practice Coding with Problems</title></head><body>Home</body></html>"));

        server.start();

        TrackerProperties props = new TrackerProperties();
        props.setCodechefBaseUrl("http://127.0.0.1:" + port);
        props.setCodechefMaxConcurrentRequests(1);
        props.setCodechefRequestDelayMs(0);
        props.setCodechefRequestJitterMs(0);
        props.setCodechefMinDelayMs(0);
        props.setCodechefMaxDelayMs(0);
        props.setCodechefBlockBackoffMs(List.of(10L));
        props.setClientMaxRetries(0);
        client = new CodeChefClient(props, new ObjectMapper());
    }

    @AfterAll
    static void tearDown() {
        if (server != null) server.stop(0);
    }

    @BeforeEach
    void reset() {
        recentHits.clear();
        profileHits.clear();
    }

    @Test
    void between12hAnd24hChecksProfileFirstAndFallsBackToRecentUntilPublished() {
        CodeChefClient.RunSession session = client.newRunSession();

        // Not yet confirmed published for anyone: checks profile first, then falls back to /recent/user (Option 1).
        ContestStudentResult rYes = fetch(contest271(), "R1", "u17_recent_yes", session);
        assertEquals("Yes", rYes.attended());
        assertEquals("1", rYes.problemsSolved());
        assertEquals(1, hits(profileHits, "u17_recent_yes"));
        assertEquals(1, hits(recentHits, "u17_recent_yes"));

        ContestStudentResult rNo = fetch(contest271(), "R2", "u17_recent_no", session);
        assertEquals("No", rNo.attended());
        assertEquals("NA", rNo.problemsSolved());
        assertEquals(1, hits(profileHits, "u17_recent_no"));
        assertEquals(1, hits(recentHits, "u17_recent_no"));

        // Now one student confirms START271 IS published in profile history -> skips /recent/user!
        ContestStudentResult pubYes = fetch(contest271(), "R3", "u17_pub_yes", session);
        assertEquals("Yes", pubYes.attended());
        assertEquals("1", pubYes.problemsSolved());
        assertEquals(1, hits(profileHits, "u17_pub_yes"));
        assertEquals(0, hits(recentHits, "u17_pub_yes"));

        // Remaining student NOT in profile -> goes straight to profile, skips /recent/user completely, returns No/NA!
        ContestStudentResult afterNo = fetch(contest271(), "R4", "u17_after_pub_no", session);
        assertEquals("No", afterNo.attended());
        assertEquals("NA", afterNo.problemsSolved());
        assertEquals(CellStatus.SUCCESS, afterNo.statusType());
        assertEquals(1, hits(profileHits, "u17_after_pub_no"));
        assertEquals(0, hits(recentHits, "u17_after_pub_no"));
    }

    @Test
    void between24hAnd7dGoesStraightToProfileAndNeverReturnsPending() {
        CodeChefClient.RunSession session = client.newRunSession();

        ContestStudentResult yes = fetch(contest3d, "R1", "u3d_pub_yes", session);
        assertEquals("Yes", yes.attended());
        assertEquals("1", yes.problemsSolved());
        assertEquals(0, hits(recentHits, "u3d_pub_yes"));

        ContestStudentResult no = fetch(contest3d, "R2", "u3d_absent", session);
        assertEquals("No", no.attended());
        assertEquals("NA", no.problemsSolved());
        assertEquals(CellStatus.SUCCESS, no.statusType());
        assertEquals(0, hits(recentHits, "u3d_absent"));
    }

    @Test
    void under12hKeepsRecentFirstUntilOneStudentConfirmsPublished() {
        CodeChefClient.RunSession session = client.newRunSession();

        // <12h and unpublished: stays on /recent/user first (0 profile hits!)
        ContestStudentResult first = fetch(contest2h, "R1", "u2_recent_yes", session);
        assertEquals("Yes", first.attended());
        assertEquals(1, hits(recentHits, "u2_recent_yes"));
        assertEquals(0, hits(profileHits, "u2_recent_yes"));

        // One student falls back to profile and confirms START272 is published!
        ContestStudentResult trigger = fetch(contest2h, "R2", "u2_trigger_fallback_to_profile", session);
        assertEquals("Yes", trigger.attended());
        assertEquals(1, hits(recentHits, "u2_trigger_fallback_to_profile"));
        assertEquals(1, hits(profileHits, "u2_trigger_fallback_to_profile"));

        // Subsequent students skip /recent/user completely!
        ContestStudentResult nextYes = fetch(contest2h, "R3", "u2_after_pub_yes", session);
        assertEquals("Yes", nextYes.attended());
        assertEquals(0, hits(recentHits, "u2_after_pub_yes"));
        assertEquals(1, hits(profileHits, "u2_after_pub_yes"));

        ContestStudentResult nextNo = fetch(contest2h, "R4", "u2_after_pub_no", session);
        assertEquals("No", nextNo.attended());
        assertEquals("NA", nextNo.problemsSolved());
        assertEquals(0, hits(recentHits, "u2_after_pub_no"));
        assertEquals(1, hits(profileHits, "u2_after_pub_no"));
    }

    @Test
    void failedAndInvalidProfilesAreNeverConvertedToNo() {
        CodeChefClient.RunSession session = client.newRunSession();

        ContestStudentResult missing = fetch(contest3d, "R1", "u_missing_404", session);
        assertEquals("Error", missing.attended());
        assertEquals(CellStatus.INVALID_USER, missing.statusType());

        ContestStudentResult redirected = fetch(contest3d, "R4", "u_redirect_home", session);
        assertEquals("Error", redirected.attended());
        assertEquals(CellStatus.INVALID_USER, redirected.statusType());
        assertEquals("Check username in Excel", redirected.hint());

        ContestStudentResult blocked = fetch(contest3d, "R2", "u_blocked_403", session);
        assertEquals("Error", blocked.attended());
        assertEquals(CellStatus.BLOCKED, blocked.statusType());

        ContestStudentResult incomplete = fetch(contest3d, "R3", "u_incomplete", session);
        assertEquals("Error", incomplete.attended());
        assertEquals(CellStatus.INCOMPLETE, incomplete.statusType());
    }

    private ContestSelection contest271() {
        return contest17h;
    }

    private ContestStudentResult fetch(ContestSelection c, String reg, String handle, CodeChefClient.RunSession session) {
        return client.fetchContestsForStudent(List.of(c), reg, handle, handle, session).get(c.contestKey());
    }

    private static int hits(Map<String, AtomicInteger> map, String key) {
        return map.getOrDefault(key, new AtomicInteger()).get();
    }

    private static String fmt(long epoch) {
        return ZonedDateTime.ofInstant(Instant.ofEpochSecond(epoch), IST).format(RECENT_FMT);
    }

    private static String row(String time, String slug, String prob, String score, String verdict) {
        return """
                <tr>
                  <td title='%s'><span>%s</span></td>
                  <td title='%s'><a href='/%s/problems/%s'>%s</a></td>
                  <td title='%s'><span title='%s'>%s</span></td>
                  <td title='JAVA'>JAVA</td><td title='View'>View</td>
                </tr>
                """.formatted(time, time, prob, slug, prob, prob, score, verdict, score);
    }

    private static String profileHtml(String code, String name, String solvedProb) {
        return """
                <html><body>
                  <div class="rating-number">1500</div>
                  <script>var all_rating = [{"code":"%s","name":"%s"}];</script>
                  <section class="rating-data-section problems-solved">
                    <div class="content"><h5>%s</h5><p><span>%s</span></p></div>
                  </section>
                </body></html>
                """.formatted(code, name, name, solvedProb);
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, int status, String ct, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", ct);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
