package com.cptracker;

import com.cptracker.model.StudentPlatformStats;
import com.cptracker.service.UploadRateLimiter;
import com.cptracker.service.client.CodeChefClient;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase6CodeChefTests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockCcServer;
    private static int mockPort;
    private static final Map<String, AtomicInteger> userRequestCounts = new ConcurrentHashMap<>();
    private static final AtomicBoolean unblockFlakyUser = new AtomicBoolean(false);

    @BeforeAll
    static void startMockCodeChefServer() throws Exception {
        mockCcServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockCcServer.getAddress().getPort();

        mockCcServer.createContext("/api/list/contests/past", exchange -> {
            String resp = """
                    {
                      "status": "success",
                      "contests": [
                        {
                          "contest_code": "START264",
                          "contest_name": "Starters 264 (Rated)",
                          "contest_start_date_iso": "2026-11-11T20:00:00+05:30",
                          "contest_end_date_iso": "2026-11-11T22:00:00+05:30"
                        },
                        {
                          "contest_code": "START262",
                          "contest_name": "Starters 262",
                          "contest_start_date_iso": "2026-10-31T20:00:00Z",
                          "contest_end_date_iso": "2026-10-31T22:00:00Z"
                        }
                      ]
                    }
                    """;
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCcServer.createContext("/users/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String handle = path.substring("/users/".length());
            int attemptNum = userRequestCounts.computeIfAbsent(handle, k -> new AtomicInteger(0)).incrementAndGet();

            int status = 200;
            String body;
            if ("demo_cc_retry_succeed".equals(handle)) {
                if (attemptNum == 1) {
                    status = 429;
                    exchange.getResponseHeaders().add("Retry-After", "1");
                    body = "Too Many Requests";
                } else {
                    body = """
                            <html><body>
                              <div class="rating-number">1520</div>
                              <section class='rating-data-section problems-solved'><h3>Total Problems Solved: 55</h3></section>
                            </body></html>
                            """;
                }
            } else if ("demo_cc_flaky".equals(handle)) {
                if (!unblockFlakyUser.get()) {
                    status = 403;
                    body = "<html><head><title>Just a moment...</title></head><body>_cf_chl_opt</body></html>";
                } else {
                    body = """
                            <html><body>
                              <div class="rating-number">1750</div>
                              <script>
                                var all_rating = [{"code":"START264C","name":"Starters 264 (Rated)"}];
                              </script>
                              <section class='rating-data-section problems-solved'>
                                <h3>Total Problems Solved: 80</h3>
                                <div class='content'>
                                  <h5>Starters 264 (Div 3)</h5>
                                  <p><span>P1</span>, <span>P2</span></p>
                                </div>
                              </section>
                            </body></html>
                            """;
                }
            } else if ("demo_cc_solved".equals(handle)) {
                body = """
                        <html><body>
                          <div class="rating-number">1642</div>
                          <script>
                            var all_rating = [{"code":"START264D","name":"Starters 264 (Rated till 6 Star)"}];
                          </script>
                          <section class='rating-data-section problems-solved'>
                            <h3>Total Problems Solved: 145</h3>
                            <div class='content'>
                              <h5>Starters 264 (Div 4)</h5>
                              <p><span>PROB1</span>, <span>PROB2</span>, <span>PROB3</span></p>
                            </div>
                          </section>
                        </body></html>
                        """;
            } else if ("demo_cc_zero".equals(handle)) {
                body = """
                        <html><body>
                          <div class="rating-number">1410</div>
                          <script>
                            var all_rating = [{"code":"START264C","name":"Starters 264 (Rated)"}];
                          </script>
                          <section class='rating-data-section problems-solved'>
                            <h3>Total Problems Solved: 40</h3>
                            <div class='content'>
                              <h5>Practice</h5>
                              <p><span>PRAC1</span></p>
                            </div>
                          </section>
                        </body></html>
                        """;
            } else if ("demo_cc_no".equals(handle)) {
                body = """
                        <html><body>
                          <div class="rating-number">1205</div>
                          <script>
                            var all_rating = [{"code":"START260D","name":"Starters 260 (Rated)"}];
                          </script>
                          <section class='rating-data-section problems-solved'>
                            <h3>Total Problems Solved: 22</h3>
                            <div class='content'>
                              <h5>Starters 260 (Div 4)</h5>
                              <p><span>OLD1</span></p>
                            </div>
                          </section>
                        </body></html>
                        """;
            } else if ("demo_cc_unrated".equals(handle)) {
                body = """
                        <html><body>
                          <div class="rating-number">0</div>
                          <script>var all_rating = [];</script>
                          <section class='rating-data-section problems-solved'>
                            <h3>Total Problems Solved: 12</h3>
                          </section>
                        </body></html>
                        """;
            } else if ("demo_cc_blocked".equals(handle)) {
                status = 403;
                body = "<html><head><title>Just a moment...</title></head><body>_cf_chl_opt</body></html>";
            } else {
                status = 404;
                body = "<html><body>The username specified does not exist.</body></html>";
            }

            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCcServer.start();
    }

    @AfterAll
    static void stopMockServer() {
        if (mockCcServer != null) {
            mockCcServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
        registry.add("tracker.codechef-base-url", () -> "http://127.0.0.1:" + mockPort);
        registry.add("tracker.codechef-request-delay-ms", () -> "0");
        registry.add("tracker.codechef-request-jitter-ms", () -> "0");
        registry.add("tracker.codechef-block-backoff-ms", () -> "10,20,30");
        registry.add("tracker.codechef-contest-cache-minutes", () -> "0");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @Autowired
    private CodeChefClient codeChefClient;

    @BeforeEach
    void resetRateLimiter() {
        rateLimiter.reset();
        userRequestCounts.clear();
        unblockFlakyUser.set(false);
    }

    @Test
    void listsCodeChefContestsOnIstDate() throws Exception {
        // 2026-10-31T20:00:00Z is 2026-11-01 01:30 AM IST, so 2026-10-31 IST must return 0 contests.
        mockMvc.perform(get("/api/codechef/contests").param("date", "2026-10-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(0)));

        mockMvc.perform(get("/api/codechef/contests").param("date", "2026-11-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(1)))
                .andExpect(jsonPath("$.contests[0].code").value("START262"));

        mockMvc.perform(get("/api/codechef/contests").param("date", "2026-11-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(1)))
                .andExpect(jsonPath("$.contests[0].code").value("START264"));
    }

    @Test
    void fetchesCodeChefContestAttendanceWritesFirstEmptyColsAndDeletesTempFolder() throws Exception {
        byte[] workbookBytes = buildCodeChefWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cc_solved", "Yes", "2"),
                List.of("24DEMO002", "Sample Student Two", "demo_cc_zero", "No", "NA"),
                List.of("24DEMO003", "Sample Student Three", "demo_cc_no", "No", "NA"),
                List.of("24DEMO004", "Sample Student Four", "demo_cc_blocked", "Yes", "1"),
                List.of("24DEMO005", "Sample Student Five", "missing_cc_user", "No", "NA"),
                List.of("24DEMO006", "Sample Student Six", "", "No", "NA")
        ));

        MockMultipartFile file = new MockMultipartFile(
                "file", "cc_students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "CodeChef"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        String body = """
                {
                  "contestCode": "START264",
                  "contestName": "Starters 264 (Rated)",
                  "contestDate": "2026-11-11"
                }
                """;

        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/codechef/contest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.platform").value("CodeChef"))
                .andReturn();
        String taskId = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("taskId").asText();

        for (int i = 0; i < 30; i++) {
            MvcResult progRes = mockMvc.perform(get("/api/progress/" + taskId))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(progRes.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                break;
            }
            Thread.sleep(50);
        }

        MvcResult downloadRes = mockMvc.perform(get("/api/jobs/" + jobId + "/download/" + taskId))
                .andExpect(status().isOk())
                .andReturn();
        assertFalse(Files.exists(tempRoot.resolve(jobId)));

        byte[] downloaded = downloadRes.getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(downloaded))) {
            Sheet sheet = wb.getSheet("CodeChef");
            DataFormatter fmt = new DataFormatter();

            // Older columns 3 & 4 must remain intact.
            assertEquals("2026-11-04 Starters 263 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(4)));

            // New contest columns written into cols 5 & 6.
            assertEquals("11-11-2026 Starters 264 (Rated) - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(5)));
            assertEquals("11-11-2026 Starters 264 (Rated) - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(6)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("3", fmt.formatCellValue(sheet.getRow(1).getCell(6)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(2).getCell(5)));
            assertEquals("0", fmt.formatCellValue(sheet.getRow(2).getCell(6)));

            assertEquals("No", fmt.formatCellValue(sheet.getRow(3).getCell(5)));
            assertEquals("NA", fmt.formatCellValue(sheet.getRow(3).getCell(6)));

            assertEquals("Error", fmt.formatCellValue(sheet.getRow(4).getCell(5)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(4).getCell(6)));

            assertEquals("Error", fmt.formatCellValue(sheet.getRow(5).getCell(5)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(5).getCell(6)));

            assertEquals("Error", fmt.formatCellValue(sheet.getRow(6).getCell(5)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(6).getCell(6)));
        }
    }

    @Test
    void fetchesCodeChefRatingAndTotalSolvedForRanking() {
        StudentPlatformStats rated = codeChefClient.fetchProfileStats("24DEMO001", "Sample Student One", "demo_cc_solved");
        assertFalse(rated.error());
        assertTrue(rated.hasRating());
        assertEquals(1642.0, rated.rating());
        assertEquals(145, rated.totalSolved());

        StudentPlatformStats unrated = codeChefClient.fetchProfileStats("24DEMO002", "Sample Student Two", "demo_cc_unrated");
        assertFalse(unrated.error());
        assertFalse(unrated.hasRating());
        assertNull(unrated.rating());
        assertEquals(12, unrated.totalSolved());

        StudentPlatformStats missing = codeChefClient.fetchProfileStats("24DEMO003", "Sample Student Three", "missing_cc_user");
        assertTrue(missing.error());

        StudentPlatformStats blocked = codeChefClient.fetchProfileStats("24DEMO004", "Sample Student Four", "demo_cc_blocked");
        assertTrue(blocked.error());
        assertEquals(4, userRequestCounts.get("demo_cc_blocked").get());
    }

    @Test
    void respectsRetryAfterOn429AndCachesProfileWithinSingleRun() throws Exception {
        long startedMs = System.currentTimeMillis();
        StudentPlatformStats retried = codeChefClient.fetchProfileStats(
                "24DEMO010", "Retry Student", "demo_cc_retry_succeed"
        );
        long elapsedMs = System.currentTimeMillis() - startedMs;

        assertFalse(retried.error());
        assertEquals(1520.0, retried.rating());
        assertEquals(2, userRequestCounts.get("demo_cc_retry_succeed").get());
        assertTrue(elapsedMs >= 900, "Expected Retry-After: 1s wait before retry, took " + elapsedMs + "ms");

        userRequestCounts.clear();
        byte[] workbookBytes = buildCodeChefWorkbook(List.of(
                List.of("24DEMO011", "Student A", "demo_cc_solved", "Yes", "1"),
                List.of("24DEMO012", "Student B", "demo_cc_solved", "Yes", "1")
        ));
        MockMultipartFile file = new MockMultipartFile(
                "file", "cc_cache.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );
        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload").file(file).param("platforms", "CodeChef"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        String body = """
                {"contestCode":"START264","contestName":"Starters 264 (Rated)","contestDate":"2026-11-11"}
                """;
        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/codechef/contest")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andReturn();
        String taskId = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("taskId").asText();

        waitForTaskCompletion("/api/progress/" + taskId);
        // Same username fetched only once within the run despite 2 rows sharing the handle.
        assertEquals(1, userRequestCounts.get("demo_cc_solved").get());
    }

    @Test
    void retryFailedOnlyReRunsErrorStudentsForContestAndRankingWithoutRefetchingSucceeded() throws Exception {
        byte[] workbookBytes = buildCodeChefWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cc_solved", "Yes", "1"),
                List.of("24DEMO002", "Sample Student Two", "demo_cc_flaky", "No", "NA")
        ));

        // 1. CodeChef Contest Retry Failed Only
        String contestJobId = uploadCodeChefWorkbook(workbookBytes);
        String contestBody = """
                {"contestCode":"START264","contestName":"Starters 264 (Rated)","contestDate":"2026-11-11"}
                """;
        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + contestJobId + "/codechef/contest")
                        .contentType(MediaType.APPLICATION_JSON).content(contestBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String firstTaskId = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("taskId").asText();
        JsonNode firstDone = waitForTaskCompletion("/api/progress/" + firstTaskId);
        assertEquals(2, firstDone.path("completed").asInt());
        assertEquals(1, firstDone.path("blockedCount").asInt());
        assertEquals("Error", firstDone.path("results").get(1).path("problemsSolved").asText());

        userRequestCounts.clear();
        unblockFlakyUser.set(true);

        MvcResult retryStart = mockMvc.perform(post("/api/jobs/" + contestJobId + "/retry/" + firstTaskId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        String retryTaskId = objectMapper.readTree(retryStart.getResponse().getContentAsString()).path("taskId").asText();
        JsonNode retryDone = waitForTaskCompletion("/api/progress/" + retryTaskId);
        assertEquals(1, retryDone.path("completed").asInt());
        assertEquals(0, retryDone.path("blockedCount").asInt());
        // Already-succeeded student was NOT re-fetched.
        assertNull(userRequestCounts.get("demo_cc_solved"));
        assertEquals(1, userRequestCounts.get("demo_cc_flaky").get());

        MvcResult downloadRes = mockMvc.perform(get("/api/jobs/" + contestJobId + "/download/" + retryTaskId))
                .andExpect(status().isOk())
                .andReturn();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(downloadRes.getResponse().getContentAsByteArray()))) {
            Sheet sheet = wb.getSheet("CodeChef");
            DataFormatter fmt = new DataFormatter();
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("3", fmt.formatCellValue(sheet.getRow(1).getCell(6)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(2).getCell(5)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(2).getCell(6)));
        }

        // 2. Ranking Retry Failed Only
        unblockFlakyUser.set(false);
        userRequestCounts.clear();
        String rankingJobId = uploadCodeChefWorkbook(workbookBytes);
        String rankingBody = """
                {"platforms":["CodeChef"],"metric":"RATING"}
                """;
        MvcResult rkStart = mockMvc.perform(post("/api/jobs/" + rankingJobId + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON).content(rankingBody))
                .andExpect(status().isAccepted())
                .andReturn();
        String firstRkId = objectMapper.readTree(rkStart.getResponse().getContentAsString()).path("taskId").asText();
        JsonNode rkDone = waitForTaskCompletion("/api/ranking/progress/" + firstRkId);
        assertEquals(1, rkDone.path("blockedCount").asInt());
        assertEquals(1, rkDone.path("retryableCount").asInt());
        assertTrue(rkDone.path("ranking").path("partial").asBoolean());
        assertEquals("Incomplete", rkDone.path("ranking").path("combinedRows").get(1).path("scoreDisplay").asText());
        assertEquals("Partial", rkDone.path("ranking").path("combinedRows").get(1).path("rawDisplayByPlatform").path("CodeChef").asText());

        userRequestCounts.clear();
        unblockFlakyUser.set(true);

        MvcResult rkRetryStart = mockMvc.perform(post("/api/jobs/" + rankingJobId + "/ranking/retry/" + firstRkId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        String retryRkId = objectMapper.readTree(rkRetryStart.getResponse().getContentAsString()).path("taskId").asText();
        JsonNode retryRkDone = waitForTaskCompletion("/api/ranking/progress/" + retryRkId);
        assertEquals(0, retryRkDone.path("blockedCount").asInt());
        assertNull(userRequestCounts.get("demo_cc_solved"));
        assertEquals("24DEMO002", retryRkDone.path("ranking").path("combinedRows").get(0).path("registerNumber").asText());
        assertEquals("24DEMO001", retryRkDone.path("ranking").path("combinedRows").get(1).path("registerNumber").asText());
    }

    private String uploadCodeChefWorkbook(byte[] workbookBytes) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "cc_retry.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );
        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload").file(file).param("platforms", "CodeChef"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();
    }

    private JsonNode waitForTaskCompletion(String progressUrl) throws Exception {
        for (int i = 0; i < 60; i++) {
            MvcResult progRes = mockMvc.perform(get(progressUrl))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(progRes.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                return node;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Task did not complete in time: " + progressUrl);
    }

    private byte[] buildCodeChefWorkbook(List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("CodeChef");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Register Number");
            header.createCell(1).setCellValue("Name");
            header.createCell(2).setCellValue("Username");
            header.createCell(3).setCellValue("2026-11-04 Starters 263 - Attended");
            header.createCell(4).setCellValue("2026-11-04 Starters 263 - Solved");

            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> vals = rows.get(r);
                for (int c = 0; c < vals.size(); c++) {
                    row.createCell(c).setCellValue(vals.get(c));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
