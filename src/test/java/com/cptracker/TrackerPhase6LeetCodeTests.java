package com.cptracker;

import com.cptracker.model.StudentPlatformStats;
import com.cptracker.service.UploadRateLimiter;
import com.cptracker.service.client.LeetCodeClient;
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
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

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
class TrackerPhase6LeetCodeTests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockLcServer;
    private static int mockPort;
    private static long nov1IstStart;
    private static long dec13IstStart;
    private static final AtomicBoolean publishDec13History = new AtomicBoolean(false);

    @BeforeAll
    static void startMockLeetCodeServer() throws Exception {
        mockLcServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockLcServer.getAddress().getPort();

        // 2026-10-31T20:00:00Z = 2026-11-01 01:30 AM IST (Nov 1 in IST)
        nov1IstStart = Instant.parse("2026-10-31T20:00:00Z").getEpochSecond();
        // 2026-12-13 08:00:00 IST = 2026-12-13T02:30:00Z
        dec13IstStart = Instant.parse("2026-12-13T02:30:00Z").getEpochSecond();
        long futureStart = Instant.now().getEpochSecond() + 86400;

        ObjectMapper mapper = new ObjectMapper();
        mockLcServer.createContext("/graphql", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode reqJson = mapper.readTree(reqBody);
            String query = reqJson.path("query").asText("");
            String username = reqJson.path("variables").path("username").asText("");
            String titleSlug = reqJson.path("variables").path("titleSlug").asText("");

            String respJson;
            if (query.contains("allContests")) {
                respJson = """
                        {
                          "data": {
                            "allContests": [
                              {"title": "Weekly Contest 532", "titleSlug": "weekly-contest-532", "startTime": %d, "duration": 5400},
                              {"title": "Weekly Contest 526", "titleSlug": "weekly-contest-526", "startTime": %d, "duration": 5400},
                              {"title": "Future Weekly", "titleSlug": "future-weekly", "startTime": %d, "duration": 5400}
                            ]
                          }
                        }
                        """.formatted(dec13IstStart, nov1IstStart, futureStart);
            } else if (query.contains("getContestDetail")) {
                if ("weekly-contest-532".equals(titleSlug)) {
                    respJson = """
                            {
                              "data": {
                                "contest": {
                                  "title": "Weekly Contest 532",
                                  "startTime": %d,
                                  "duration": 5400,
                                  "questions": [
                                    {"titleSlug": "demo-q1"},
                                    {"titleSlug": "demo-q2"},
                                    {"titleSlug": "demo-q3"},
                                    {"titleSlug": "demo-q4"}
                                  ]
                                }
                              }
                            }
                            """.formatted(dec13IstStart);
                } else {
                    respJson = """
                            {
                              "data": {
                                "contest": {
                                  "title": "Weekly Contest 526",
                                  "startTime": %d,
                                  "duration": 5400,
                                  "questions": [{"titleSlug": "nov-q1"}]
                                }
                              }
                            }
                            """.formatted(nov1IstStart);
                }
            } else if (query.contains("userContestRankingHistory")) {
                respJson = buildUserContestAndRecentResponse(username);
            } else {
                respJson = buildProfileStatsResponse(username);
            }

            byte[] bytes = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockLcServer.start();
    }

    private static String buildUserContestAndRecentResponse(String username) {
        if ("demo_lc_1".equals(username)) {
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_1"},
                        "userContestRankingHistory": [
                          {"attended": true, "problemsSolved": 3, "contest": {"title": "Weekly Contest 526", "startTime": %d}}
                        ],
                        "recentSubmissionList": [],
                        "recentAcSubmissionList": []
                      }
                    }
                    """.formatted(nov1IstStart);
        }
        if ("demo_lc_2".equals(username)) {
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_2"},
                        "userContestRankingHistory": [
                          {"attended": false, "problemsSolved": 0, "contest": {"title": "Weekly Contest 526", "startTime": %d}}
                        ],
                        "recentSubmissionList": [],
                        "recentAcSubmissionList": []
                      }
                    }
                    """.formatted(nov1IstStart);
        }
        if ("demo_lc_fb_yes".equals(username)) {
            if (publishDec13History.get()) {
                return """
                        {
                          "data": {
                            "matchedUser": {"username": "demo_lc_fb_yes"},
                            "userContestRankingHistory": [
                              {"attended": true, "problemsSolved": 3, "contest": {"title": "Weekly Contest 532", "startTime": %d}}
                            ],
                            "recentSubmissionList": [],
                            "recentAcSubmissionList": []
                          }
                        }
                        """.formatted(dec13IstStart);
            }
            long inside1 = dec13IstStart + 300;
            long inside2 = dec13IstStart + 900;
            long afterContest = dec13IstStart + 6000;
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_fb_yes"},
                        "userContestRankingHistory": [],
                        "recentSubmissionList": [
                          {"titleSlug": "demo-q3", "timestamp": "%d", "statusDisplay": "Accepted"},
                          {"titleSlug": "demo-q2", "timestamp": "%d", "statusDisplay": "Accepted"},
                          {"titleSlug": "demo-q2", "timestamp": "%d", "statusDisplay": "Wrong Answer"},
                          {"titleSlug": "demo-q1", "timestamp": "%d", "statusDisplay": "Accepted"},
                          {"titleSlug": "other-practice", "timestamp": "%d", "statusDisplay": "Accepted"}
                        ],
                        "recentAcSubmissionList": [
                          {"titleSlug": "demo-q3", "timestamp": "%d"},
                          {"titleSlug": "demo-q2", "timestamp": "%d"},
                          {"titleSlug": "demo-q1", "timestamp": "%d"}
                        ]
                      }
                    }
                    """.formatted(afterContest, inside2, inside2 - 20, inside1, inside1, afterContest, inside2, inside1);
        }
        if ("demo_lc_fb_zero".equals(username)) {
            if (publishDec13History.get()) {
                return """
                        {
                          "data": {
                            "matchedUser": {"username": "demo_lc_fb_zero"},
                            "userContestRankingHistory": [
                              {"attended": true, "problemsSolved": 0, "contest": {"title": "Weekly Contest 532", "startTime": %d}}
                            ],
                            "recentSubmissionList": [],
                            "recentAcSubmissionList": []
                          }
                        }
                        """.formatted(dec13IstStart);
            }
            long inside = dec13IstStart + 500;
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_fb_zero"},
                        "userContestRankingHistory": [],
                        "recentSubmissionList": [
                          {"titleSlug": "demo-q1", "timestamp": "%d", "statusDisplay": "Wrong Answer"}
                        ],
                        "recentAcSubmissionList": []
                      }
                    }
                    """.formatted(inside);
        }
        if ("demo_lc_fb_no".equals(username)) {
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_fb_no"},
                        "userContestRankingHistory": [],
                        "recentSubmissionList": [
                          {"titleSlug": "other-practice", "timestamp": "%d", "statusDisplay": "Accepted"}
                        ],
                        "recentAcSubmissionList": [
                          {"titleSlug": "other-practice", "timestamp": "%d"}
                        ]
                      }
                    }
                    """.formatted(dec13IstStart + 9000, dec13IstStart + 9000);
        }
        if ("demo_lc_fb_cutoff".equals(username)) {
            StringBuilder subs = new StringBuilder();
            long afterTs = dec13IstStart + 10_000;
            for (int i = 0; i < 20; i++) {
                if (i > 0) {
                    subs.append(",");
                }
                subs.append("""
                        {"titleSlug": "other-practice", "timestamp": "%d", "statusDisplay": "Accepted"}
                        """.formatted(afterTs + i));
            }
            return """
                    {
                      "data": {
                        "matchedUser": {"username": "demo_lc_fb_cutoff"},
                        "userContestRankingHistory": [],
                        "recentSubmissionList": [%s],
                        "recentAcSubmissionList": [%s]
                      }
                    }
                    """.formatted(subs, subs);
        }
        return """
                {
                  "data": {
                    "matchedUser": null,
                    "userContestRankingHistory": null,
                    "recentSubmissionList": null,
                    "recentAcSubmissionList": null
                  }
                }
                """;
    }

    private static String buildProfileStatsResponse(String username) {
        if ("demo_lc_1".equals(username)) {
            return """
                    {
                      "data": {
                        "matchedUser": {
                          "username": "demo_lc_1",
                          "submitStatsGlobal": {
                            "acSubmissionNum": [
                              {"difficulty": "All", "count": 240},
                              {"difficulty": "Easy", "count": 100}
                            ]
                          }
                        },
                        "userContestRanking": {"rating": 1725.5, "attendedContestsCount": 12}
                      }
                    }
                    """;
        }
        if ("demo_lc_2".equals(username)) {
            return """
                    {
                      "data": {
                        "matchedUser": {
                          "username": "demo_lc_2",
                          "submitStatsGlobal": {
                            "acSubmissionNum": [
                              {"difficulty": "All", "count": 85}
                            ]
                          }
                        },
                        "userContestRanking": null
                      }
                    }
                    """;
        }
        return """
                {"data": {"matchedUser": null, "userContestRanking": null}}
                """;
    }

    @AfterAll
    static void stopMockServer() {
        if (mockLcServer != null) {
            mockLcServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
        registry.add("tracker.leetcode-api-url", () -> "http://127.0.0.1:" + mockPort + "/graphql");
        registry.add("tracker.leetcode-request-delay-ms", () -> "0");
        registry.add("tracker.leetcode-contest-cache-minutes", () -> "0");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @Autowired
    private LeetCodeClient leetCodeClient;

    @BeforeEach
    void resetState() {
        rateLimiter.reset();
        publishDec13History.set(false);
    }

    @Test
    void listsLeetCodeContestsOnIstDate() throws Exception {
        mockMvc.perform(get("/api/leetcode/contests").param("date", "2026-10-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(0)));

        mockMvc.perform(get("/api/leetcode/contests").param("date", "2026-11-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(1)))
                .andExpect(jsonPath("$.contests[0].title").value("Weekly Contest 526"));
    }

    @Test
    void fetchesLeetCodeContestWritesToLeetCodeSheetAndDeletesTempDir() throws Exception {
        byte[] workbook = buildLeetCodeWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_lc_1"),
                List.of("24DEMO002", "Sample Student Two", "demo_lc_2"),
                List.of("24DEMO003", "Sample Student Three", "missing_lc_user"),
                List.of("24DEMO004", "Sample Student Four", "")
        ));

        byte[] downloaded = runLeetCodeContest(
                workbook,
                "weekly-contest-526",
                "Weekly Contest 526",
                "2026-11-01",
                nov1IstStart
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(downloaded))) {
            Sheet sheet = wb.getSheet("LeetCode");
            DataFormatter fmt = new DataFormatter();
            assertEquals("2026-11-01 Weekly Contest 526 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("2026-11-01 Weekly Contest 526 - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(4)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("3", fmt.formatCellValue(sheet.getRow(1).getCell(4)));

            assertEquals("No", fmt.formatCellValue(sheet.getRow(2).getCell(3)));
            assertEquals("NA", fmt.formatCellValue(sheet.getRow(2).getCell(4)));

            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(3)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(4)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(4).getCell(3)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(4).getCell(4)));
        }
    }

    @Test
    void usesFallbackForRecentContestAndWritesCleanColumns() throws Exception {
        byte[] baseWithOlderContest;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("LeetCode");
            Row h = sheet.createRow(0);
            h.createCell(0).setCellValue("Register Number");
            h.createCell(1).setCellValue("Name");
            h.createCell(2).setCellValue("Username");
            h.createCell(3).setCellValue("2026-11-01 Weekly Contest 526 - Attended");
            h.createCell(4).setCellValue("2026-11-01 Weekly Contest 526 - Solved");

            List<List<String>> rows = List.of(
                    List.of("24DEMO001", "Student Attended", "demo_lc_fb_yes", "Yes", "1"),
                    List.of("24DEMO002", "Student Zero Solves", "demo_lc_fb_zero", "No", "NA"),
                    List.of("24DEMO003", "Student Not Attended", "demo_lc_fb_no", "No", "NA"),
                    List.of("24DEMO004", "Student Cutoff", "demo_lc_fb_cutoff", "Yes", "2"),
                    List.of("24DEMO005", "Student Invalid", "missing_lc_user", "Error", "Error")
            );
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> vals = rows.get(r);
                for (int c = 0; c < vals.size(); c++) {
                    row.createCell(c).setCellValue(vals.get(c));
                }
            }
            wb.write(out);
            baseWithOlderContest = out.toByteArray();
        }

        // Recent contest not in userContestRankingHistory yet -> Fallback writes directly into cols 5 & 6
        publishDec13History.set(false);
        byte[] afterFallback = runLeetCodeContest(
                baseWithOlderContest,
                "weekly-contest-532",
                "Weekly Contest 532",
                "2026-12-13",
                dec13IstStart
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterFallback))) {
            Sheet sheet = wb.getSheet("LeetCode");
            DataFormatter fmt = new DataFormatter();

            // Older contest cols 3 & 4 untouched
            assertEquals("2026-11-01 Weekly Contest 526 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));

            // Cols 5 & 6 written with clean headers (no Provisional suffix)
            assertEquals("2026-12-13 Weekly Contest 532 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(5)));
            assertEquals("2026-12-13 Weekly Contest 532 - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(6)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(6)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(2).getCell(5)));
            assertEquals("0", fmt.formatCellValue(sheet.getRow(2).getCell(6)));

            assertEquals("No", fmt.formatCellValue(sheet.getRow(3).getCell(5)));
            assertEquals("0", fmt.formatCellValue(sheet.getRow(3).getCell(6)));

            assertEquals("Incomplete", fmt.formatCellValue(sheet.getRow(4).getCell(5)));
            assertEquals("Incomplete", fmt.formatCellValue(sheet.getRow(4).getCell(6)));

            assertEquals("Error", fmt.formatCellValue(sheet.getRow(5).getCell(5)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(5).getCell(6)));
        }
    }

    @Test
    void fetchesLeetCodeRatingAndTotalSolvedForRanking() {
        StudentPlatformStats rated = leetCodeClient.fetchProfileStats("24DEMO001", "Sample Student One", "demo_lc_1");
        assertFalse(rated.error());
        assertTrue(rated.hasRating());
        assertEquals(1725.5, rated.rating());
        assertEquals(240, rated.totalSolved());

        StudentPlatformStats unrated = leetCodeClient.fetchProfileStats("24DEMO002", "Sample Student Two", "demo_lc_2");
        assertFalse(unrated.error());
        assertFalse(unrated.hasRating());
        assertNull(unrated.rating());
        assertEquals(85, unrated.totalSolved());

        StudentPlatformStats missing = leetCodeClient.fetchProfileStats("24DEMO003", "Sample Student Three", "missing_lc_user");
        assertTrue(missing.error());
    }

    private byte[] runLeetCodeContest(
            byte[] workbookBytes,
            String titleSlug,
            String contestTitle,
            String contestDate,
            long startTimeSeconds
    ) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "lc_students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "LeetCode"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        String body = """
                {
                  "titleSlug": "%s",
                  "contestTitle": "%s",
                  "contestDate": "%s",
                  "startTimeSeconds": %d
                }
                """.formatted(titleSlug, contestTitle, contestDate, startTimeSeconds);

        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/leetcode/contest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.platform").value("LeetCode"))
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
        return downloadRes.getResponse().getContentAsByteArray();
    }

    private byte[] buildLeetCodeWorkbook(List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("LeetCode");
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
            wb.write(out);
            return out.toByteArray();
        }
    }
}
