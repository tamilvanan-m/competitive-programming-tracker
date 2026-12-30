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
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies CodeChef recent-activity relative boundary handling within 24h of contest end.
 */
class CodeChefRecentBoundaryTests {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter RECENT_FMT =
            DateTimeFormatter.ofPattern("hh:mm a dd/MM/yy", Locale.ENGLISH);

    private static HttpServer server;
    private static CodeChefClient client;
    private static ContestSelection recentContest;
    private static String oldExactTime;
    private static String insideExactTime;

    @BeforeAll
    static void setUp() throws Exception {
        long nowEpoch = Instant.now().getEpochSecond();
        // Contest ended 2 hours ago (started 4 hours ago) — inside the <24h window.
        long endEpoch = nowEpoch - 2L * 3_600L;
        long startEpoch = endEpoch - 2L * 3_600L;

        oldExactTime = ZonedDateTime.ofInstant(Instant.ofEpochSecond(startEpoch - 7L * 86_400L), IST)
                .format(RECENT_FMT);
        insideExactTime = ZonedDateTime.ofInstant(Instant.ofEpochSecond(startEpoch + 30L * 60L), IST)
                .format(RECENT_FMT);

        recentContest = new ContestSelection(
                "CodeChef",
                "START271",
                "Starters 271",
                ZonedDateTime.ofInstant(Instant.ofEpochSecond(startEpoch), IST).toLocalDate().toString(),
                startEpoch,
                endEpoch,
                "",
                ""
        );

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/contests/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String json;
            if (path.endsWith("/START271") || path.endsWith("/START271C")) {
                json = """
                        {"problems":{"REALP1":{},"REALP2":{}}}
                        """;
            } else {
                json = "{}";
            }
            send(exchange, 200, "application/json", json);
        });

        server.createContext("/recent/user", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String handle = query != null && query.contains("user_handle=")
                    ? query.substring(query.indexOf("user_handle=") + "user_handle=".length()).split("&")[0]
                    : "";

            if ("published_profile_user".equals(handle)) {
                send(exchange, 403, "text/plain", "blocked");
                return;
            }

            String rowsHtml = switch (handle) {
                // Row 31 replica: practice BULLET + old START270C BROKENKEYS with "3 hours ago" + older exact row
                case "practice_only_relative" -> """
                        <tr><th>Time</th><th>Problem</th><th>Result</th><th>Lang</th><th>Sol</th></tr>
                        <tr>
                          <td title='3 hours ago'><span>3 hours ago</span></td>
                          <td title='BULLET'><a href='/practice/course/logical-problems/DIFF800/problems/BULLET'>BULLET</a></td>
                          <td title='(100)'><span title='accepted'>(100)</span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        <tr>
                          <td title='3 hours ago'><span>3 hours ago</span></td>
                          <td title='BROKENKEYS'><a href='/problems/BROKENKEYS'>BROKENKEYS</a></td>
                          <td title=''><span title='wrong answer'></span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        <tr>
                          <td title='%s'><span>%s</span></td>
                          <td title='BROKENKEYS'><a href='/START270C/problems/BROKENKEYS'>BROKENKEYS</a></td>
                          <td title='(100)'><span title='accepted'>(100)</span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        """.formatted(oldExactTime, oldExactTime);

                // Actual START271C problem with relative time inside +-1h of start/end
                case "real_contest_relative" -> """
                        <tr><th>Time</th><th>Problem</th><th>Result</th><th>Lang</th><th>Sol</th></tr>
                        <tr>
                          <td title='3 hours ago'><span>3 hours ago</span></td>
                          <td title='REALP1'><a href='/START271C/problems/REALP1'>REALP1</a></td>
                          <td title='(100)'><span title='accepted'>(100)</span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        <tr>
                          <td title='%s'><span>%s</span></td>
                          <td title='OLD'><a href='/START270C/problems/OLD'>OLD</a></td>
                          <td title='(100)'><span title='accepted'>(100)</span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        """.formatted(oldExactTime, oldExactTime);

                // Actual START271C problem with exact timestamp inside contest window (1 AC, 1 WA)
                case "real_contest_exact" -> """
                        <tr><th>Time</th><th>Problem</th><th>Result</th><th>Lang</th><th>Sol</th></tr>
                        <tr>
                          <td title='%s'><span>%s</span></td>
                          <td title='REALP1'><a href='/START271C/problems/REALP1'>REALP1</a></td>
                          <td title='(100)'><span title='accepted'>(100)</span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        <tr>
                          <td title='%s'><span>%s</span></td>
                          <td title='REALP2'><a href='/START271C/problems/REALP2'>REALP2</a></td>
                          <td title=''><span title='wrong answer'></span></td>
                          <td title='JAVA'>JAVA</td><td title='View'>View</td>
                        </tr>
                        """.formatted(insideExactTime, insideExactTime, insideExactTime, insideExactTime);

                default -> "<tr><th>Time</th></tr>";
            };

            String payload = "{\"max_page\":1,\"content\":" + new ObjectMapper().writeValueAsString("<table>" + rowsHtml + "</table>") + "}";
            send(exchange, 200, "application/json", payload);
        });

        server.createContext("/users/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String handle = path.substring("/users/".length());
            String html;
            if ("published_profile_user".equals(handle)) {
                html = """
                        <html><body>
                          <div class="rating-number">1450</div>
                          <script>var all_rating = [{"code":"START271C","name":"Starters 271 (Rated)"}];</script>
                          <section class="rating-data-section problems-solved">
                            <div class="content"><h5>Starters 271 (Rated)</h5><p><span>REALP1</span></p></div>
                          </section>
                        </body></html>
                        """;
            } else {
                html = """
                        <html><body>
                          <div class="rating-number">1200</div>
                          <script>var all_rating = [];</script>
                          <section class="rating-data-section problems-solved"><h3>Total Problems Solved: 10</h3></section>
                        </body></html>
                        """;
            }
            send(exchange, 200, "text/html; charset=UTF-8", html);
        });

        server.start();

        TrackerProperties props = new TrackerProperties();
        props.setCodechefBaseUrl("http://127.0.0.1:" + port);
        props.setCodechefRequestDelayMs(0);
        props.setCodechefRequestJitterMs(0);
        props.setCodechefMinDelayMs(0);
        props.setCodechefMaxDelayMs(0);
        props.setCodechefBlockBackoffMs(java.util.List.of(10L));
        props.setClientMaxRetries(0);
        client = new CodeChefClient(props, new ObjectMapper());
    }

    @AfterAll
    static void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, int status, String ct, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", ct);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static ContestStudentResult fetchOne(String regNo, String name, String handle) {
        return client.fetchContestsForStudent(
                java.util.List.of(recentContest), regNo, name, handle, client.newRunSession(null)
        ).get(recentContest.contestKey());
    }

    @Test
    void practiceAndOldContestRelativeTimesDoNotTriggerPending() {
        ContestStudentResult res = fetchOne("21CS032", "Mithra", "practice_only_relative");
        assertEquals("No", res.attended());
        assertEquals("NA", res.problemsSolved());
        assertEquals(CellStatus.SUCCESS, res.statusType());
    }

    @Test
    void realContestRelativeTimeNearBoundaryStillReturnsPendingWithin24h() {
        ContestStudentResult res = fetchOne("21CS099", "Boundary User", "real_contest_relative");
        assertEquals("Pending", res.attended());
        assertEquals("Pending", res.problemsSolved());
        assertEquals(CellStatus.INCOMPLETE, res.statusType());
    }

    @Test
    void realContestExactSubmissionInWindowReturnsYesAndSolvedCount() {
        ContestStudentResult res = fetchOne("21CS035", "Exact User", "real_contest_exact");
        assertEquals("Yes", res.attended());
        assertEquals("1", res.problemsSolved());
        assertEquals(CellStatus.SUCCESS, res.statusType());
    }

    @Test
    void publishedProfileReturnsYesEvenWithin24h() {
        ContestStudentResult res = fetchOne("21CS031", "Published User", "published_profile_user");
        assertEquals("Yes", res.attended());
        assertEquals("1", res.problemsSolved());
        assertEquals(CellStatus.SUCCESS, res.statusType());
    }
}
