package com.cptracker;

import com.cptracker.service.UploadRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase5RankingTests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockServer;
    private static int mockPort;
    private static final AtomicBoolean unblockFlakyMax = new AtomicBoolean(false);

    @BeforeAll
    static void startMockPlatforms() throws Exception {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockServer.getAddress().getPort();

        // Codeforces /user.info & /user.status
        mockServer.createContext("/cf/user.info", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String handle = extractQueryParam(query, "handles");
            String body = switch (handle) {
                case "demo_cf_alice" -> """
                        {"status":"OK","result":[{"handle":"demo_cf_alice","rating":2000}]}
                        """;
                case "demo_cf_bob" -> """
                        {"status":"OK","result":[{"handle":"demo_cf_bob","rating":1500}]}
                        """;
                case "demo_cf_charlie" -> """
                        {"status":"OK","result":[{"handle":"demo_cf_charlie"}]}
                        """;
                default -> """
                        {"status":"FAILED","comment":"handles: User with handle %s not found"}
                        """.formatted(handle);
            };
            sendJson(exchange, 200, body);
        });

        long dec10MidIst = Instant.parse("2026-12-10T10:00:00Z").getEpochSecond();
        long dec01Ist = Instant.parse("2026-12-01T10:00:00Z").getEpochSecond();

        mockServer.createContext("/cf/user.status", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String handle = extractQueryParam(query, "handle");
            String body;
            if ("demo_cf_alice".equals(handle)) {
                // 3 total solved (1 duplicate OK + 1 WA ignored), only 1 in Dec 10 window
                body = """
                        {"status":"OK","result":[
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":100,"index":"A","name":"One"}},
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":100,"index":"A","name":"One"}},
                          {"creationTimeSeconds":%d,"verdict":"WRONG_ANSWER","problem":{"contestId":100,"index":"B","name":"Two"}},
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":90,"index":"A","name":"Older1"}},
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":90,"index":"B","name":"Older2"}}
                        ]}
                        """.formatted(dec10MidIst, dec10MidIst + 60, dec10MidIst + 120, dec01Ist, dec01Ist + 60);
            } else if ("demo_cf_bob".equals(handle)) {
                // 2 total solved, BOTH inside Dec 10 window -> ranks ahead of Alice in Dec 10 range!
                body = """
                        {"status":"OK","result":[
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":101,"index":"A","name":"P1"}},
                          {"creationTimeSeconds":%d,"verdict":"OK","problem":{"contestId":101,"index":"B","name":"P2"}}
                        ]}
                        """.formatted(dec10MidIst, dec10MidIst + 30);
            } else if ("demo_cf_charlie".equals(handle)) {
                body = """
                        {"status":"OK","result":[]}
                        """;
            } else {
                body = """
                        {"status":"FAILED","comment":"handle: User not found"}
                        """;
            }
            sendJson(exchange, 200, body);
        });

        // LeetCode /graphql
        ObjectMapper mapper = new ObjectMapper();
        mockServer.createContext("/lc/graphql", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode reqJson = mapper.readTree(reqBody);
            String username = reqJson.path("variables").path("username").asText("");
            String body = switch (username) {
                case "demo_lc_alice" -> """
                        {
                          "data": {
                            "matchedUser": {"submitStatsGlobal": {"acSubmissionNum": [{"difficulty":"All","count":250}]}},
                            "userContestRanking": {"rating": 2500.0, "attendedContestsCount": 15}
                          }
                        }
                        """;
                case "demo_lc_bob" -> """
                        {
                          "data": {
                            "matchedUser": {"submitStatsGlobal": {"acSubmissionNum": [{"difficulty":"All","count":180}]}},
                            "userContestRanking": {"rating": 2000.0, "attendedContestsCount": 10}
                          }
                        }
                        """;
                case "demo_lc_dave" -> """
                        {
                          "data": {
                            "matchedUser": {"submitStatsGlobal": {"acSubmissionNum": [{"difficulty":"All","count":50}]}},
                            "userContestRanking": {"rating": 1800.0, "attendedContestsCount": 4}
                          }
                        }
                        """;
                default -> """
                        {"data":{"matchedUser":null,"userContestRanking":null}}
                        """;
            };
            sendJson(exchange, 200, body);
        });

        // CodeChef /cc/users/<handle>
        mockServer.createContext("/cc/users/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String handle = path.substring("/cc/users/".length());
            int status = 200;
            String body;
            switch (handle) {
                case "demo_cc_alice" -> body = """
                        <html><body>
                          <div class="rating-number">0</div>
                          <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 100</h3></section>
                        </body></html>
                        """;
                case "demo_cc_bob" -> body = """
                        <html><body>
                          <div class="rating-number">1600</div>
                          <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 90</h3></section>
                        </body></html>
                        """;
                case "demo_cc_charlie" -> body = """
                        <html><body>
                          <div class="rating-number">1200</div>
                          <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 60</h3></section>
                        </body></html>
                        """;
                case "demo_cc_dave" -> body = """
                        <html><body>
                          <div class="rating-number">1400</div>
                          <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 30</h3></section>
                        </body></html>
                        """;
                case "demo_cc_slow" -> {
                    try {
                        Thread.sleep(600);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    body = """
                            <html><body>
                              <div class="rating-number">1550</div>
                              <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 45</h3></section>
                            </body></html>
                            """;
                }
                case "demo_cc_flaky_max" -> {
                    if (!unblockFlakyMax.get()) {
                        status = 403;
                        body = "<html><head><title>Just a moment...</title></head><body>_cf_chl_opt</body></html>";
                    } else {
                        body = """
                                <html><body>
                                  <div class="rating-number">2400</div>
                                  <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 150</h3></section>
                                </body></html>
                                """;
                    }
                }
                default -> {
                    status = 404;
                    body = "The username specified does not exist.";
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockServer.setExecutor(Executors.newCachedThreadPool());
        mockServer.start();
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json)
            throws java.io.IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String extractQueryParam(String query, String key) {
        if (query == null) {
            return "";
        }
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length == 2 && key.equals(parts[0])) {
                return URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    @AfterAll
    static void stopMockServer() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
        registry.add("tracker.codeforces-api-base-url", () -> "http://127.0.0.1:" + mockPort + "/cf");
        registry.add("tracker.codeforces-request-delay-ms", () -> "0");
        registry.add("tracker.leetcode-api-url", () -> "http://127.0.0.1:" + mockPort + "/lc/graphql");
        registry.add("tracker.leetcode-request-delay-ms", () -> "0");
        registry.add("tracker.codechef-base-url", () -> "http://127.0.0.1:" + mockPort + "/cc");
        registry.add("tracker.codechef-request-delay-ms", () -> "0");
        registry.add("tracker.codechef-request-jitter-ms", () -> "0");
        registry.add("tracker.codechef-block-backoff-ms", () -> "10,20,30");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @BeforeEach
    void resetLimiter() {
        rateLimiter.reset();
        unblockFlakyMax.set(false);
    }

    @Test
    void computesCombinedAndPerPlatformRatingRankingAndExportsWorkbook() throws Exception {
        byte[] workbookBytes = buildThreeSheetWorkbook();
        String jobId = uploadWorkbook(workbookBytes, "Codeforces", "LeetCode", "CodeChef");

        String body = """
                {
                  "platforms": ["Codeforces", "LeetCode", "CodeChef"],
                  "metric": "RATING"
                }
                """;
        JsonNode completed = runAndPollRanking(jobId, body);
        JsonNode ranking = completed.path("ranking");

        assertEquals(2000.0, ranking.path("maxRatingByPlatform").path("Codeforces").asDouble());
        assertEquals(2500.0, ranking.path("maxRatingByPlatform").path("LeetCode").asDouble());
        assertEquals(1600.0, ranking.path("maxRatingByPlatform").path("CodeChef").asDouble());

        JsonNode combined = ranking.path("combinedRows");
        assertEquals(4, combined.size());

        // Rank #1: Bob (75.00 + 80.00 + 100.00) / 3 = 85.00
        assertEquals("1", combined.get(0).path("rankDisplay").asText());
        assertEquals("24DEMO002", combined.get(0).path("registerNumber").asText());
        assertEquals("85.00", combined.get(0).path("scoreDisplay").asText());

        // Rank #2: Alice (100.00 + 100.00 + 0) / 3 = 66.67
        assertEquals("2", combined.get(1).path("rankDisplay").asText());
        assertEquals("24DEMO001", combined.get(1).path("registerNumber").asText());
        assertEquals("66.67", combined.get(1).path("scoreDisplay").asText());

        // Rank #3: Charlie (CF unrated=0, LC missing from sheet=0, CC 1200/1600=75.00) -> 25.00
        assertEquals("3", combined.get(2).path("rankDisplay").asText());
        assertEquals("24DEMO003", combined.get(2).path("registerNumber").asText());
        assertEquals("25.00", combined.get(2).path("scoreDisplay").asText());

        // Last row: Dave (invalid CF handle -> Check username / Incomplete, never 0, NOT retryable)
        assertFalse(ranking.path("partial").asBoolean());
        assertEquals(0, ranking.path("totalRetryableCount").asInt());
        assertEquals("Incomplete", combined.get(3).path("rankDisplay").asText());
        assertEquals("24DEMO004", combined.get(3).path("registerNumber").asText());
        assertEquals("Incomplete", combined.get(3).path("scoreDisplay").asText());
        assertEquals("Check username", combined.get(3).path("rawDisplayByPlatform").path("Codeforces").asText());
        assertEquals("INVALID_USER", combined.get(3).path("cellStatusByPlatform").path("Codeforces").asText());
        assertEquals("Check username in Excel", combined.get(3).path("hintByPlatform").path("Codeforces").asText());

        // Per-platform Codeforces order: Alice (#1, 2000), Bob (#2, 1500), Charlie (#3, No rating), Dave (Check username)
        JsonNode cfRows = ranking.path("platformRows").path("Codeforces");
        assertEquals(4, cfRows.size());
        assertEquals("24DEMO001", cfRows.get(0).path("registerNumber").asText());
        assertEquals("24DEMO002", cfRows.get(1).path("registerNumber").asText());
        assertEquals("No rating", cfRows.get(2).path("scoreDisplay").asText());
        assertEquals("Check username", cfRows.get(3).path("scoreDisplay").asText());

        // Permanent INVALID_USER errors must NOT be retryable.
        String taskId = completed.path("taskId").asText();
        mockMvc.perform(post("/api/jobs/" + jobId + "/ranking/retry/" + taskId))
                .andExpect(status().isBadRequest());

        MvcResult dlRes = mockMvc.perform(get("/api/jobs/" + jobId + "/ranking/download/" + taskId)
                        .param("filename", "demo_batch.xlsx"))
                .andExpect(status().isOk())
                .andReturn();
        assertFalse(Files.exists(tempRoot.resolve(jobId)));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(dlRes.getResponse().getContentAsByteArray()))) {
            Sheet combinedSheet = wb.getSheet("Combined Ranking");
            assertNotNull(combinedSheet);
            assertNotNull(wb.getSheet("Codeforces Ranking"));
            assertNotNull(wb.getSheet("LeetCode Ranking"));
            assertNotNull(wb.getSheet("CodeChef Ranking"));

            DataFormatter fmt = new DataFormatter();
            assertEquals("24DEMO002", fmt.formatCellValue(combinedSheet.getRow(1).getCell(1)));
            assertEquals("Incomplete", fmt.formatCellValue(combinedSheet.getRow(4).getCell(0)));
        }
    }

    @Test
    void computesAllTimeProblemsSolvedRankingAcrossPlatforms() throws Exception {
        byte[] workbookBytes = buildThreeSheetWorkbook();
        String jobId = uploadWorkbook(workbookBytes, "Codeforces", "LeetCode", "CodeChef");

        String body = """
                {
                  "platforms": ["Codeforces", "LeetCode", "CodeChef"],
                  "metric": "SOLVED_ALL_TIME"
                }
                """;
        JsonNode completed = runAndPollRanking(jobId, body);
        JsonNode combined = completed.path("ranking").path("combinedRows");

        // Alice: CF 3 + LC 250 + CC 100 = 353
        assertEquals("1", combined.get(0).path("rankDisplay").asText());
        assertEquals("24DEMO001", combined.get(0).path("registerNumber").asText());
        assertEquals("353", combined.get(0).path("scoreDisplay").asText());

        // Bob: CF 2 + LC 180 + CC 90 = 272
        assertEquals("2", combined.get(1).path("rankDisplay").asText());
        assertEquals("24DEMO002", combined.get(1).path("registerNumber").asText());
        assertEquals("272", combined.get(1).path("scoreDisplay").asText());

        // Charlie: CF 0 + LC missing(0) + CC 60 = 60
        assertEquals("3", combined.get(2).path("rankDisplay").asText());
        assertEquals("24DEMO003", combined.get(2).path("registerNumber").asText());
        assertEquals("60", combined.get(2).path("scoreDisplay").asText());

        // Dave: invalid CF -> Incomplete
        assertEquals("Incomplete", combined.get(3).path("scoreDisplay").asText());
        assertEquals("Check username", combined.get(3).path("rawDisplayByPlatform").path("Codeforces").asText());
    }

    @Test
    void supportsCodeforcesDateRangeSolvedRankingAndRejectsUnsupportedPlatforms() throws Exception {
        byte[] workbookBytes = buildThreeSheetWorkbook();
        String jobId = uploadWorkbook(workbookBytes, "Codeforces", "LeetCode");

        String badBody = """
                {
                  "platforms": ["Codeforces", "LeetCode"],
                  "metric": "SOLVED_DATE_RANGE",
                  "startDate": "2026-12-10",
                  "endDate": "2026-12-10"
                }
                """;
        mockMvc.perform(post("/api/jobs/" + jobId + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badBody))
                .andExpect(status().isBadRequest());

        String cfOnlyBody = """
                {
                  "platforms": ["Codeforces"],
                  "metric": "SOLVED_DATE_RANGE",
                  "startDate": "2026-12-10",
                  "endDate": "2026-12-10"
                }
                """;
        JsonNode completed = runAndPollRanking(jobId, cfOnlyBody);
        JsonNode cfRows = completed.path("ranking").path("platformRows").path("Codeforces");

        // Bob solved 2 on 2026-12-10 IST, Alice solved 1 unique on 2026-12-10 IST, Charlie 0, Dave Check username
        assertEquals("24DEMO002", cfRows.get(0).path("registerNumber").asText());
        assertEquals("2", cfRows.get(0).path("scoreDisplay").asText());
        assertEquals("24DEMO001", cfRows.get(1).path("registerNumber").asText());
        assertEquals("1", cfRows.get(1).path("scoreDisplay").asText());
        assertEquals("24DEMO003", cfRows.get(2).path("registerNumber").asText());
        assertEquals("0", cfRows.get(2).path("scoreDisplay").asText());
        assertEquals("Check username", cfRows.get(3).path("scoreDisplay").asText());
    }

    @Test
    void runsPlatformsInParallelAndRecalculatesMaxRatingAfterRetry() throws Exception {
        // 1. Slow CodeChef (600ms) must not block Codeforces & LeetCode from completing immediately in parallel.
        byte[] parallelWb;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeSheet(wb.createSheet("Codeforces"), List.of(List.of("24DEMO001", "Alice", "demo_cf_alice")));
            writeSheet(wb.createSheet("LeetCode"), List.of(List.of("24DEMO001", "Alice", "demo_lc_alice")));
            writeSheet(wb.createSheet("CodeChef"), List.of(List.of("24DEMO001", "Alice", "demo_cc_slow")));
            wb.write(out);
            parallelWb = out.toByteArray();
        }
        String parallelJobId = uploadWorkbook(parallelWb, "Codeforces", "LeetCode", "CodeChef");
        MvcResult pStart = mockMvc.perform(post("/api/jobs/" + parallelJobId + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"platforms":["Codeforces","LeetCode","CodeChef"],"metric":"RATING"}
                                """))
                .andExpect(status().isAccepted())
                .andReturn();
        String pTaskId = objectMapper.readTree(pStart.getResponse().getContentAsString()).path("taskId").asText();

        Thread.sleep(200);
        MvcResult midProg = mockMvc.perform(get("/api/ranking/progress/" + pTaskId))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode midNode = objectMapper.readTree(midProg.getResponse().getContentAsString());
        assertEquals("COMPLETED", midNode.path("platformProgress").path("Codeforces").path("status").asText());
        assertEquals("COMPLETED", midNode.path("platformProgress").path("LeetCode").path("status").asText());
        assertEquals("RUNNING", midNode.path("platformProgress").path("CodeChef").path("status").asText());

        // Ranking must wait for all platforms before completing.
        assertEquals("RUNNING", midNode.path("status").asText());
        waitForRanking(pTaskId);

        // 2. Partial ranking with 1 retryable (CodeChef BLOCKED) and 1 non-retryable (CF INVALID_USER).
        byte[] retryWb;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeSheet(wb.createSheet("Codeforces"), List.of(
                    List.of("24DEMO001", "Alice", "demo_cf_alice"),
                    List.of("24DEMO002", "Bob", "demo_cf_bob"),
                    List.of("24DEMO003", "Dave", "missing_cf_handle")
            ));
            writeSheet(wb.createSheet("CodeChef"), List.of(
                    List.of("24DEMO001", "Alice", "demo_cc_bob"),
                    List.of("24DEMO002", "Bob", "demo_cc_flaky_max"),
                    List.of("24DEMO003", "Dave", "demo_cc_charlie")
            ));
            wb.write(out);
            retryWb = out.toByteArray();
        }
        String rkJobId = uploadWorkbook(retryWb, "Codeforces", "CodeChef");
        JsonNode firstDone = runAndPollRanking(
                rkJobId,
                """
                {"platforms":["Codeforces","CodeChef"],"metric":"RATING"}
                """
        );
        JsonNode r1 = firstDone.path("ranking");
        assertTrue(r1.path("partial").asBoolean());
        assertEquals(1, r1.path("totalRetryableCount").asInt()); // ONLY Bob's CodeChef block, NOT Dave's invalid CF
        assertTrue(r1.path("warningMessage").asText().contains("CodeChef"));
        assertEquals(1600.0, r1.path("maxRatingByPlatform").path("CodeChef").asDouble());

        // Retry after unblocking Bob's 2400 CodeChef profile -> maxRating recalculates from 1600 to 2400!
        unblockFlakyMax.set(true);
        String firstTaskId = firstDone.path("taskId").asText();
        MvcResult retryStart = mockMvc.perform(post("/api/jobs/" + rkJobId + "/ranking/retry/" + firstTaskId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        String retryTaskId = objectMapper.readTree(retryStart.getResponse().getContentAsString()).path("taskId").asText();
        JsonNode retryDone = waitForRanking(retryTaskId);
        JsonNode r2 = retryDone.path("ranking");

        assertFalse(r2.path("partial").asBoolean());
        assertEquals(0, r2.path("totalRetryableCount").asInt());
        assertEquals(2400.0, r2.path("maxRatingByPlatform").path("CodeChef").asDouble());

        // Alice: CF (2000/2000=100) + CC (1600/2400=66.67) -> avg 83.33; Bob: CF (1500/2000=75) + CC (2400/2400=100) -> avg 87.50
        JsonNode combined2 = r2.path("combinedRows");
        assertEquals("24DEMO002", combined2.get(0).path("registerNumber").asText());
        assertEquals("87.50", combined2.get(0).path("scoreDisplay").asText());
        assertEquals("24DEMO001", combined2.get(1).path("registerNumber").asText());
        assertEquals("83.33", combined2.get(1).path("scoreDisplay").asText());
        // Dave remains Incomplete / Check username
        assertEquals("24DEMO003", combined2.get(2).path("registerNumber").asText());
        assertEquals("Incomplete", combined2.get(2).path("scoreDisplay").asText());
        assertEquals("Check username", combined2.get(2).path("rawDisplayByPlatform").path("Codeforces").asText());
    }

    private JsonNode waitForRanking(String taskId) throws Exception {
        for (int i = 0; i < 60; i++) {
            MvcResult progRes = mockMvc.perform(get("/api/ranking/progress/" + taskId))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(progRes.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                return node;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Ranking task did not complete in time");
    }

    private String uploadWorkbook(byte[] workbookBytes, String... platforms) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "ranking_demo.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );
        var req = multipart("/api/upload").file(file);
        for (String p : platforms) {
            req.param("platforms", p);
        }
        MvcResult uploadRes = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();
    }

    private JsonNode runAndPollRanking(String jobId, String jsonBody) throws Exception {
        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(jobId))
                .andReturn();
        String taskId = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("taskId").asText();

        for (int i = 0; i < 40; i++) {
            MvcResult progRes = mockMvc.perform(get("/api/ranking/progress/" + taskId))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(progRes.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                return node;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Ranking task did not complete in time");
    }

    private byte[] buildThreeSheetWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeSheet(wb.createSheet("Codeforces"), List.of(
                    List.of("24DEMO001", "Sample Alice", "demo_cf_alice"),
                    List.of("24DEMO002", "Sample Bob", "demo_cf_bob"),
                    List.of("24DEMO003", "Sample Charlie", "demo_cf_charlie"),
                    List.of("24DEMO004", "Sample Dave", "missing_cf_handle")
            ));
            // Charlie is intentionally omitted from LeetCode sheet (tests missing-on-platform = 0)
            writeSheet(wb.createSheet("LeetCode"), List.of(
                    List.of("24DEMO001", "Sample Alice", "demo_lc_alice"),
                    List.of("24DEMO002", "Sample Bob", "demo_lc_bob"),
                    List.of("24DEMO004", "Sample Dave", "demo_lc_dave")
            ));
            writeSheet(wb.createSheet("CodeChef"), List.of(
                    List.of("24DEMO001", "Sample Alice", "demo_cc_alice"),
                    List.of("24DEMO002", "Sample Bob", "demo_cc_bob"),
                    List.of("24DEMO003", "Sample Charlie", "demo_cc_charlie"),
                    List.of("24DEMO004", "Sample Dave", "demo_cc_dave")
            ));
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void writeSheet(Sheet sheet, List<List<String>> rows) {
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("Register Number");
        header.createCell(1).setCellValue("Name");
        header.createCell(2).setCellValue("Username");

        for (int r = 0; r < rows.size(); r++) {
            Row row = sheet.createRow(r + 1);
            List<String> vals = rows.get(r);
            for (int c = 0; c < vals.size(); c++) {
                row.createCell(c).setCellValue(vals.get(c));
            }
        }
    }
}
