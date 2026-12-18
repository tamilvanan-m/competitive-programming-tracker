package com.cptracker;

import com.cptracker.service.UploadRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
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

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase2Tests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockCfServer;
    private static int mockPort;

    @BeforeAll
    static void startMockCodeforcesServer() throws Exception {
        mockCfServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockCfServer.getAddress().getPort();

        // 2026-08-04T18:00:00Z = 2026-08-04 23:30 IST (still Aug 4 in IST)
        long aug4IstEpoch = Instant.parse("2026-08-04T18:00:00Z").getEpochSecond();
        // 2026-08-04T19:00:00Z = 2026-08-05 00:30 IST (Aug 5 in IST!)
        long aug5IstEpoch = Instant.parse("2026-08-04T19:00:00Z").getEpochSecond();

        mockCfServer.createContext("/api/contest.list", exchange -> {
            String json = """
                    {
                      "status": "OK",
                      "result": [
                        {"id": 2101, "name": "Demo Round IST Aug 4", "phase": "FINISHED", "durationSeconds": 7200, "startTimeSeconds": %d},
                        {"id": 2102, "name": "Demo Round IST Aug 5", "phase": "FINISHED", "durationSeconds": 7200, "startTimeSeconds": %d},
                        {"id": 2103, "name": "Upcoming Round", "phase": "BEFORE", "durationSeconds": 7200, "startTimeSeconds": %d}
                      ]
                    }
                    """.formatted(aug4IstEpoch, aug5IstEpoch, aug4IstEpoch);
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCfServer.createContext("/api/contest.status", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String json;
            int statusCode = 200;

            if (query != null && query.contains("handle=demo_cf_1")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}},
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}},
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2101, "index": "B", "name": "Beta"}},
                            {"verdict": "OK", "author": {"participantType": "PRACTICE"}, "problem": {"contestId": 2101, "index": "C", "name": "Gamma"}}
                          ]
                        }
                        """;
            } else if (query != null && query.contains("handle=demo_cf_2")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"verdict": "OK", "author": {"participantType": "VIRTUAL"}, "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}}
                          ]
                        }
                        """;
            } else {
                statusCode = 400;
                json = """
                        {"status": "FAILED", "comment": "handle: User with handle missing_cf_user not found"}
                        """;
            }

            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCfServer.start();
    }

    @AfterAll
    static void stopMockServer() {
        if (mockCfServer != null) {
            mockCfServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
        registry.add("tracker.codeforces-api-base-url", () -> "http://127.0.0.1:" + mockPort + "/api");
        registry.add("tracker.codeforces-request-delay-ms", () -> "0");
        registry.add("tracker.codeforces-contest-cache-minutes", () -> "0");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @BeforeEach
    void resetRateLimiter() {
        rateLimiter.reset();
    }

    @Test
    void listsContestsMatchingIstDateAndExcludesUpcoming() throws Exception {
        mockMvc.perform(get("/api/codeforces/contests").param("date", "2026-08-04"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(1)))
                .andExpect(jsonPath("$.contests[0].id").value(2101))
                .andExpect(jsonPath("$.contests[0].name").value("Demo Round IST Aug 4"));

        mockMvc.perform(get("/api/codeforces/contests").param("date", "2026-08-05"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contests", hasSize(1)))
                .andExpect(jsonPath("$.contests[0].id").value(2102));
    }

    @Test
    void queuesContestFetchCountsUniqueLiveSolvesExcludesVirtualAndReportsErrors() throws Exception {
        byte[] xlsx = buildCodeforcesWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cf_1"),
                List.of("24DEMO002", "Sample Student Two", "demo_cf_2"),
                List.of("24DEMO003", "Sample Student Three", ""),
                List.of("24DEMO004", "Sample Student Four", "missing_cf_user"),
                List.of("24DEMO005", "Sample Student Five", "@bad_handle")
        ));

        MockMultipartFile file = new MockMultipartFile(
                "file", "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();

        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        String bodyJson = """
                {"contestId": 2101, "contestName": "Demo Round IST Aug 4", "contestDate": "2026-08-04"}
                """;
        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/codeforces/contest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.total").value(5))
                .andReturn();

        String taskId = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("taskId").asText();

        // Poll repeatedly (> 5 times) to verify progress checks are NOT rate-limited and reach COMPLETED.
        JsonNode finalTask = null;
        for (int attempt = 0; attempt < 30; attempt++) {
            MvcResult progRes = mockMvc.perform(get("/api/progress/" + taskId))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(progRes.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                finalTask = node;
                break;
            }
            Thread.sleep(50);
        }

        assertEquals("COMPLETED", finalTask.path("status").asText());
        JsonNode results = finalTask.path("results");
        assertEquals(5, results.size());

        // Student 1: Attended live, solved A (x2) + B = 2 unique problems (C was PRACTICE so excluded)
        assertEquals("Yes", results.get(0).path("attended").asText());
        assertEquals("2", results.get(0).path("problemsSolved").asText());

        // Student 2: Only VIRTUAL submission -> No / NA
        assertEquals("No", results.get(1).path("attended").asText());
        assertEquals("NA", results.get(1).path("problemsSolved").asText());

        // Student 3, 4, 5: Blank, missing on CF, invalid handle -> Error / Error
        for (int i = 2; i <= 4; i++) {
            assertEquals("Error", results.get(i).path("attended").asText());
            assertEquals("Error", results.get(i).path("problemsSolved").asText());
        }
    }

    private byte[] buildCodeforcesWorkbook(List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Codeforces");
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
