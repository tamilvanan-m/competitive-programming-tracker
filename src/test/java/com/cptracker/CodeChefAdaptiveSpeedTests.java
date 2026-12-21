package com.cptracker;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.StudentPlatformStats;
import com.cptracker.service.client.CodeChefClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodeChefAdaptiveSpeedTests {

    private static HttpServer server;
    private static int port;
    private static byte[] profilePlainBytes;
    private static byte[] profileGzipBytes;

    private static final AtomicInteger totalHttpRequests = new AtomicInteger();
    private static final AtomicReference<String> lastUserAgent = new AtomicReference<>("");
    private static final Map<String, AtomicInteger> perHandleCalls = new ConcurrentHashMap<>();
    private static volatile boolean return429OnTrigger = false;
    private static volatile boolean tripCircuitMode = false;
    private static volatile long simulatedLatencyMs = 0L;

    @BeforeAll
    static void startServer() throws Exception {
        StringBuilder filler = new StringBuilder();
        filler.append("<html><body><div class=\"rating-number\">1642</div>");
        filler.append("<script>var all_rating=[{\"code\":\"START264D\",\"name\":\"Starters 264 (Rated)\"}];</script>");
        filler.append("<section class='rating-data-section problems-solved'><h3>Total Problems Solved: 145</h3>");
        filler.append("<div class='content'><h5>Starters 264 (Div 4)</h5><p><span>P1</span>,<span>P2</span>,<span>P3</span></p></div>");
        // Pad to realistic ~120 KB profile HTML size
        for (int i = 0; i < 1500; i++) {
            filler.append("<div class='content'><h5>Practice ").append(i).append("</h5><p><span>PR").append(i).append("</span></p></div>");
        }
        filler.append("</section></body></html>");
        profilePlainBytes = filler.toString().getBytes(StandardCharsets.UTF_8);

        ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(gzOut)) {
            gzos.write(profilePlainBytes);
        }
        profileGzipBytes = gzOut.toByteArray();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/users/", exchange -> {
            totalHttpRequests.incrementAndGet();
            lastUserAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            String handle = exchange.getRequestURI().getPath().substring("/users/".length());
            int callNum = perHandleCalls.computeIfAbsent(handle.toLowerCase(Locale.ROOT), k -> new AtomicInteger()).incrementAndGet();

            if (simulatedLatencyMs > 0) {
                try {
                    Thread.sleep(simulatedLatencyMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }

            int status = 200;
            byte[] body = profilePlainBytes;
            boolean useGzip = false;

            if (tripCircuitMode && handle.startsWith("blocked_")) {
                status = 403;
                body = "<html><title>Just a moment...</title>_cf_chl_opt</html>".getBytes(StandardCharsets.UTF_8);
            } else if (return429OnTrigger && "trigger_429".equalsIgnoreCase(handle) && callNum == 1) {
                status = 429;
                exchange.getResponseHeaders().add("Retry-After", "1");
                body = "Too Many Requests".getBytes(StandardCharsets.UTF_8);
            } else if (handle.startsWith("missing_")) {
                status = 404;
                body = "The username specified does not exist.".getBytes(StandardCharsets.UTF_8);
            } else {
                String acceptEnc = exchange.getRequestHeaders().getFirst("Accept-Encoding");
                if (acceptEnc != null && acceptEnc.contains("gzip")) {
                    body = profileGzipBytes;
                    useGzip = true;
                }
            }

            if (useGzip) {
                exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            }
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @BeforeEach
    void resetState() {
        totalHttpRequests.set(0);
        lastUserAgent.set("");
        perHandleCalls.clear();
        return429OnTrigger = false;
        tripCircuitMode = false;
        simulatedLatencyMs = 0L;
    }

    private CodeChefClient buildClient(long startDelayMs, long jitterMs, long minDelayMs, long maxDelayMs, int streak, double factor) {
        TrackerProperties props = new TrackerProperties();
        props.setCodechefBaseUrl("http://127.0.0.1:" + port);
        props.setCodechefRequestDelayMs(startDelayMs);
        props.setCodechefRequestJitterMs(jitterMs);
        props.setCodechefMinDelayMs(minDelayMs);
        props.setCodechefMaxDelayMs(maxDelayMs);
        props.setCodechefSpeedupStreak(streak);
        props.setCodechefSpeedupFactor(factor);
        props.setCodechefCircuitBreakerLimit(4);
        props.setCodechefBlockBackoffMs(List.of(20L, 40L, 60L));
        props.setCodechefContestCacheMinutes(0);
        return new CodeChefClient(props, new ObjectMapper());
    }

    @Test
    void adaptivePacerDoublesOn429AndNeverSpeedsUpAgainInSameRun() {
        CodeChefClient.AdaptivePacer pacer = new CodeChefClient.AdaptivePacer(1200, 300, 800, 6000, 10, 0.9);
        assertEquals(1200, pacer.getCurrentBaseDelayMs());

        // 10 consecutive successes reduce delay by 10%: 1200 -> 1080
        for (int i = 0; i < 10; i++) {
            pacer.onSuccess();
        }
        assertEquals(1080, pacer.getCurrentBaseDelayMs());

        // Next 20 successes hit floor of 800ms
        for (int i = 0; i < 40; i++) {
            pacer.onSuccess();
        }
        assertEquals(800, pacer.getCurrentBaseDelayMs());

        // Fresh run hits 429: 1200 -> 2400 and stays locked slow!
        CodeChefClient.AdaptivePacer blockedPacer = new CodeChefClient.AdaptivePacer(1200, 300, 800, 6000, 10, 0.9);
        blockedPacer.onBlocked();
        assertTrue(blockedPacer.isBlockedInRun());
        assertEquals(2400, blockedPacer.getCurrentBaseDelayMs());

        // Even after 25 consecutive successes, NEVER speeds up again!
        for (int i = 0; i < 25; i++) {
            blockedPacer.onSuccess();
        }
        assertEquals(2400, blockedPacer.getCurrentBaseDelayMs());

        // Second block doubles up to 4800, third caps at 6000
        blockedPacer.onBlocked();
        assertEquals(4800, blockedPacer.getCurrentBaseDelayMs());
        blockedPacer.onBlocked();
        assertEquals(6000, blockedPacer.getCurrentBaseDelayMs());
    }

    @Test
    void simulated429HonorsRetryAfterDoublesDelayAndUsesHonestUserAgent() {
        return429OnTrigger = true;
        CodeChefClient client = buildClient(1200, 0, 800, 6000, 10, 0.9);
        CodeChefClient.RunSession session = client.newRunSession();

        long t0 = System.currentTimeMillis();
        StudentPlatformStats stat = client.fetchProfileStats("R1", "Student One", "trigger_429", true, session);
        long elapsed = System.currentTimeMillis() - t0;

        assertFalse(stat.error());
        assertEquals(1642.0, stat.rating());
        assertTrue(elapsed >= 900, "Expected Retry-After: 1s wait, took " + elapsed + "ms");
        assertTrue(session.pacer().isBlockedInRun());
        assertEquals(2400, session.pacer().getCurrentBaseDelayMs());
        assertEquals("CPTracker/1.0 (+competitive-programming-tracker)", lastUserAgent.get());
        assertFalse(lastUserAgent.get().contains("Mozilla"));
        assertFalse(lastUserAgent.get().contains("Chrome"));
    }

    @Test
    void ratingOnlySkipsProblemsSolvedSectionAndReturnsSameRating() {
        CodeChefClient client = buildClient(0, 0, 0, 0, 10, 0.9);
        CodeChefClient.RunSession session = client.newRunSession();

        StudentPlatformStats ratingOnly = client.fetchProfileStats("R1", "Student One", "user_1", false, session);
        assertFalse(ratingOnly.error());
        assertEquals(1642.0, ratingOnly.rating());
        assertNull(ratingOnly.totalSolved());

        StudentPlatformStats full = client.fetchProfileStats("R2", "Student Two", "user_2", true, session);
        assertFalse(full.error());
        assertEquals(1642.0, full.rating());
        assertEquals(145, full.totalSolved());
    }

    @Test
    void circuitBreakerTripsAfterFourConsecutiveBlockedStudents() {
        tripCircuitMode = true;
        CodeChefClient client = buildClient(0, 0, 0, 0, 10, 0.9);
        CodeChefClient.RunSession session = client.newRunSession();
        List<ContestSelection> contests = List.of(
                new ContestSelection("CodeChef", "START264", "Starters 264 (Rated)", "2026-11-11", 0L, 0L, "", "")
        );

        int stoppedAt = -1;
        for (int i = 1; i <= 6; i++) {
            if (session.isCircuitTripped()) {
                stoppedAt = i;
                break;
            }
            Map<String, ContestStudentResult> res = client.fetchContestsForStudent(
                    contests, "R" + i, "Student " + i, "blocked_" + i, session
            );
            boolean anyBlocked = res.values().stream().anyMatch(r -> r.statusType() == CellStatus.BLOCKED);
            session.recordStudentOutcome(anyBlocked);
        }

        assertEquals(5, stoppedAt, "Circuit breaker should trip right after the 4th consecutive blocked student");
        assertTrue(session.isCircuitTripped());
        // 4 students * (1 initial + 3 retries) = 16 requests; students 5 & 6 not fetched!
        assertEquals(16, totalHttpRequests.get());
    }

    @Test
    void benchmark66StudentsBeforeVsAfterWithIdenticalResults() throws Exception {
        // Build 66 students: 60 unique valid, 4 duplicate handles (case-insensitive), 2 permanent 404s
        List<String> handles = new ArrayList<>();
        for (int i = 1; i <= 60; i++) {
            handles.add("student_" + i);
        }
        handles.add("STUDENT_1");
        handles.add("Student_2");
        handles.add("student_3");
        handles.add("STUDENT_4");
        handles.add("missing_1");
        handles.add("missing_2");
        assertEquals(66, handles.size());

        ContestSelection contest = new ContestSelection(
                "CodeChef", "START264", "Starters 264 (Rated)", "2026-11-11", 0L, 0L, "", ""
        );

        // 1. OLD baseline simulation (scaled 1:10 so test finishes quickly while preserving exact ratios):
        // Fixed 250ms + 0..50ms (represents 2500ms + 0..500ms), measured from FINISH, no gzip, no cache.
        simulatedLatencyMs = 20L; // represents ~200ms real network latency
        HttpClient plainClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
        long oldWaitMs = 0L, oldNetMs = 0L, oldParseMs = 0L, oldTotalStart = System.currentTimeMillis();
        int oldReqs = 0;
        long oldRawBytes = 0;
        Map<String, ContestStudentResult> oldResults = new HashMap<>();
        CodeChefClient parserHelper = buildClient(0, 0, 0, 0, 10, 0.9);
        for (int i = 0; i < handles.size(); i++) {
            String h = handles.get(i);
            if (i > 0) {
                long d = 250L + (i % 6) * 10L; // 250-300ms (1/10th of 2500-3000ms)
                Thread.sleep(d);
                oldWaitMs += d;
            }
            long ns = System.currentTimeMillis();
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/users/" + h)).GET().build();
            HttpResponse<byte[]> resp = plainClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            oldNetMs += System.currentTimeMillis() - ns;
            oldReqs++;
            oldRawBytes += resp.body().length;
            long ps = System.currentTimeMillis();
            if (resp.statusCode() == 404) {
                oldResults.put("R" + i, ContestStudentResult.error("R" + i, "S" + i, h, CellStatus.INVALID_USER, "Check username in Excel", "Username not found on CodeChef"));
            } else {
                String html = new String(resp.body(), StandardCharsets.UTF_8);
                oldResults.put("R" + i, parserHelper.fetchContestResult("START264", "Starters 264 (Rated)", "R" + i, "S" + i, h, Map.of(h.toLowerCase(Locale.ROOT), new CodeChefClient.ProfileFetchResult(true, html, "", CellStatus.SUCCESS))));
            }
            oldParseMs += System.currentTimeMillis() - ps;
        }
        long oldTotalMs = System.currentTimeMillis() - oldTotalStart;

        // 2. NEW adaptive model (exact same 1:10 scale: 120ms start, 0..30ms jitter, 80ms min, 600ms max, streak 10, factor 0.9)
        totalHttpRequests.set(0);
        perHandleCalls.clear();
        CodeChefClient newClient = buildClient(120, 30, 80, 600, 10, 0.9);
        CodeChefClient.RunSession session = newClient.newRunSession();
        Map<String, ContestStudentResult> newResults = new HashMap<>();
        long newStart = System.currentTimeMillis();
        for (int i = 0; i < handles.size(); i++) {
            String h = handles.get(i);
            Map<String, ContestStudentResult> map = newClient.fetchContestsForStudent(
                    List.of(contest), "R" + i, "S" + i, h, session
            );
            newResults.put("R" + i, map.get(contest.contestKey()));
        }
        long newTotalMs = System.currentTimeMillis() - newStart;
        CodeChefClient.RunMetrics m = session.snapshotMetrics();

        // Confirm fewer requests (62 instead of 66 — 4 duplicate handles skipped!)
        assertEquals(66, oldReqs);
        assertEquals(62, m.httpRequests());
        assertEquals(4, m.cacheHits());
        assertEquals(0, m.blocks());
        assertEquals(80, m.endDelayMs(), "Should have stepped down from 120 -> 108 -> 97 -> 87 -> 80 (min floor)");

        // Confirm 100% identical results & status types for all 66 students!
        for (int i = 0; i < handles.size(); i++) {
            String key = "R" + i;
            ContestStudentResult o = oldResults.get(key);
            ContestStudentResult n = newResults.get(key);
            assertEquals(o.attended(), n.attended(), "Mismatch attended for " + key);
            assertEquals(o.problemsSolved(), n.problemsSolved(), "Mismatch solved for " + key);
            assertEquals(o.statusType(), n.statusType(), "Mismatch statusType for " + key);
        }

        // Verify massive speedup!
        assertTrue(newTotalMs < oldTotalMs * 0.5, "Expected >2x speedup, old=" + oldTotalMs + " new=" + newTotalMs);

        System.out.println("=== 66-STUDENT BENCHMARK (1:10 TIME SCALE, REAL PARSING + 20ms/~200ms LATENCY) ===");
        System.out.printf("OLD: total=%dms wait=%dms network=%dms retry=0ms parse=%dms requests=%d rawBytes=%d avgDelay=275ms endDelay=250ms blocks=0%n",
                oldTotalMs, oldWaitMs, oldNetMs, oldParseMs, oldReqs, oldRawBytes);
        System.out.printf("NEW: total=%dms wait=%dms network=%dms retry=%dms parse=%dms requests=%d cacheHits=%d gzipBytes~=%d avgDelay=%dms endDelay=%dms blocks=%d%n",
                newTotalMs, m.waitMs(), m.networkMs(), m.retryBackoffMs(), m.parseMs(),
                m.httpRequests(), m.cacheHits(), (long) m.httpRequests() * profileGzipBytes.length,
                m.avgDelayMs(), m.endDelayMs(), m.blocks());
        System.out.printf("REAL-SCALE ESTIMATE (10x): OLD ~%.1fs -> NEW ~%.1fs (%.2fx faster)%n",
                oldTotalMs * 10.0 / 1000.0, newTotalMs * 10.0 / 1000.0, (double) oldTotalMs / newTotalMs);
    }
}
