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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase4Tests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockCfServer;
    private static int mockPort;

    @BeforeAll
    static void startMockCodeforcesServer() throws Exception {
        mockCfServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockCfServer.getAddress().getPort();

        // Exact IST boundaries for 2026-08-04:
        long aug3EndIst = Instant.parse("2026-08-03T18:29:59Z").getEpochSecond();   // 2026-08-03 23:59:59 IST
        long aug4StartIst = Instant.parse("2026-08-03T18:30:00Z").getEpochSecond(); // 2026-08-04 00:00:00 IST
        long aug4MidIst = Instant.parse("2026-08-04T10:00:00Z").getEpochSecond();   // 2026-08-04 15:30:00 IST
        long aug4EndIst = Instant.parse("2026-08-04T18:29:59Z").getEpochSecond();   // 2026-08-04 23:59:59 IST
        long aug5StartIst = Instant.parse("2026-08-04T18:30:00Z").getEpochSecond(); // 2026-08-05 00:00:00 IST

        mockCfServer.createContext("/api/user.status", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String json;
            int statusCode = 200;

            if (query != null && query.contains("handle=demo_cf_1")) {
                // Sorted newest-first like real Codeforces API
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 2102, "index": "D", "name": "Delta"}},
                            {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 2101, "index": "C", "name": "Gamma"}},
                            {"creationTimeSeconds": %d, "verdict": "WRONG_ANSWER", "problem": {"contestId": 2101, "index": "E", "name": "Epsilon"}},
                            {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}},
                            {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}},
                            {"creationTimeSeconds": %d, "verdict": "OK", "problem": {"contestId": 2100, "index": "B", "name": "Beta"}}
                          ]
                        }
                        """.formatted(aug5StartIst, aug4EndIst, aug4MidIst, aug4MidIst, aug4StartIst, aug3EndIst);
            } else if (query != null && query.contains("handle=demo_cf_2")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"creationTimeSeconds": %d, "verdict": "WRONG_ANSWER", "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}}
                          ]
                        }
                        """.formatted(aug4MidIst);
            } else {
                statusCode = 400;
                json = """
                        {"status": "FAILED", "comment": "handle: User with handle missing_user not found"}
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
    void particularDateAndRangeRespectIstBoundariesDeduplicateAndAppendColumns() throws Exception {
        byte[] initial = buildCodeforcesWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cf_1"),
                List.of("24DEMO002", "Sample Student Two", "demo_cf_2"),
                List.of("24DEMO003", "Sample Student Three", "")
        ));

        // 1. Particular Date: 2026-08-04 IST -> demo_cf_1 solved Alpha (x2) + Gamma = 2 unique problems
        byte[] afterSingleDate = runDateRangeAndDownload(initial, "2026-08-04", "2026-08-04");

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterSingleDate))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("2026-08-04 Solved", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("0", fmt.formatCellValue(sheet.getRow(2).getCell(3)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(3)));
        }

        // 2. Date Range: 2026-08-01 to 2026-08-05 IST -> demo_cf_1 solved Beta + Alpha + Gamma + Delta = 4 unique problems
        byte[] afterRange = runDateRangeAndDownload(afterSingleDate, "2026-08-01", "2026-08-05");

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterRange))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            // Old col 3 preserved
            assertEquals("2026-08-04 Solved", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(3)));

            // New range col appended at col 4
            assertEquals("2026-08-01 to 2026-08-05 Solved", fmt.formatCellValue(sheet.getRow(0).getCell(4)));
            assertEquals("4", fmt.formatCellValue(sheet.getRow(1).getCell(4)));
            assertEquals("0", fmt.formatCellValue(sheet.getRow(2).getCell(4)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(4)));
        }
    }

    @Test
    void rejectsEndDateBeforeStartDate() throws Exception {
        byte[] workbook = buildCodeforcesWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cf_1")
        ));
        MockMultipartFile file = new MockMultipartFile(
                "file", "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        mockMvc.perform(post("/api/jobs/" + jobId + "/codeforces/date-range")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"startDate": "2026-08-10", "endDate": "2026-08-05"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("earlier than start date")));
    }

    private byte[] runDateRangeAndDownload(byte[] workbookBytes, String startDate, String endDate) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/codeforces/date-range")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"startDate": "%s", "endDate": "%s"}
                                """.formatted(startDate, endDate)))
                .andExpect(status().isAccepted())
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
