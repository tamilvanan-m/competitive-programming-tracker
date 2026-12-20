package com.cptracker;

import com.cptracker.service.UploadRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase3Tests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockCfServer;
    private static int mockPort;

    @BeforeAll
    static void startMockCodeforcesServer() throws Exception {
        mockCfServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockCfServer.getAddress().getPort();

        mockCfServer.createContext("/api/contest.status", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String json;
            int statusCode = 200;

            if (query != null && query.contains("contestId=2101") && query.contains("handle=demo_cf_1")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2101, "index": "A", "name": "Alpha"}},
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2101, "index": "B", "name": "Beta"}}
                          ]
                        }
                        """;
            } else if (query != null && query.contains("contestId=2102") && query.contains("handle=demo_cf_1")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2102, "index": "A", "name": "Gamma"}}
                          ]
                        }
                        """;
            } else if (query != null && query.contains("handle=demo_cf_2")) {
                json = """
                        {"status": "OK", "result": []}
                        """;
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
    void writesResultsToFirstEmptyColumnsDeletesTempDirAndAppendsOnReupload() throws Exception {
        byte[] initialWorkbook = buildStandardWorkbook(List.of(
                List.of("24DEMO001", "Sample Student One", "demo_cf_1"),
                List.of("24DEMO002", "Sample Student Two", "demo_cf_2"),
                List.of("24DEMO003", "Sample Student Three", "")
        ));

        // First run: Contest 2101
        byte[] afterFirstRun = runContestAndDownload(
                initialWorkbook,
                2101,
                "Demo Round 1",
                "2026-08-04"
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterFirstRun))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("04-08-2026 Demo Round 1 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("04-08-2026 Demo Round 1 - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(4)));

            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(4)));
            assertEquals("No", fmt.formatCellValue(sheet.getRow(2).getCell(3)));
            assertEquals("NA", fmt.formatCellValue(sheet.getRow(2).getCell(4)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(3)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(4)));
        }

        // Second run: Re-upload the downloaded workbook and run Contest 2102
        byte[] afterSecondRun = runContestAndDownload(
                afterFirstRun,
                2102,
                "Demo Round 2",
                "2026-08-05"
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterSecondRun))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();

            // Old columns (0..4) remain untouched
            assertEquals("24DEMO001", fmt.formatCellValue(sheet.getRow(1).getCell(0)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(4)));

            // New columns appended at 5 and 6
            assertEquals("05-08-2026 Demo Round 2 - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(5)));
            assertEquals("05-08-2026 Demo Round 2 - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(6)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("1", fmt.formatCellValue(sheet.getRow(1).getCell(6)));
            assertEquals("No", fmt.formatCellValue(sheet.getRow(2).getCell(5)));
            assertEquals("NA", fmt.formatCellValue(sheet.getRow(2).getCell(6)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(5)));
            assertEquals("Error", fmt.formatCellValue(sheet.getRow(3).getCell(6)));
        }
    }

    @Test
    void appendsAfterMergedCollegeColumnsWithoutTouchingFooterRows() throws Exception {
        byte[] collegeStyle;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("CODEFORCES");
            Row r0 = sheet.createRow(0);
            r0.createCell(5).setCellValue("DATE: 01.07.2026\nExisting Round");
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 5, 6));

            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("S. NO");
            r1.createCell(1).setCellValue("REG NUMBER");
            r1.createCell(2).setCellValue("NAME");
            r1.createCell(3).setCellValue("CODEFORCES PROFILE LINK");
            r1.createCell(4).setCellValue("CODEFORCES ID");
            r1.createCell(5).setCellValue("ATTENDED");
            r1.createCell(6).setCellValue("SOLVED");

            Row s1 = sheet.createRow(2);
            s1.createCell(0).setCellValue(1);
            s1.createCell(1).setCellValue("24DEMO001");
            s1.createCell(2).setCellValue("Sample Student One");
            s1.createCell(3).setCellValue("https://codeforces.com/profile/demo_cf_1");
            s1.createCell(4).setCellValue("demo_cf_1");
            s1.createCell(5).setCellValue("Yes");
            s1.createCell(6).setCellValue(1);

            Row footer = sheet.createRow(3);
            footer.createCell(4).setCellValue("TOTAL");
            footer.createCell(5).setCellValue(1);

            wb.write(out);
            collegeStyle = out.toByteArray();
        }

        byte[] updated = runContestAndDownload(collegeStyle, 2101, "Demo Round 1", "2026-08-04");

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(updated))) {
            Sheet sheet = wb.getSheet("CODEFORCES");
            DataFormatter fmt = new DataFormatter();

            // Old columns F..G untouched
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(2).getCell(5)));
            assertEquals("1", fmt.formatCellValue(sheet.getRow(2).getCell(6)));
            // Summary footer untouched
            assertEquals("TOTAL", fmt.formatCellValue(sheet.getRow(3).getCell(4)));
            assertEquals("", fmt.formatCellValue(sheet.getRow(3).getCell(7)));

            // New merged contest header in H1:I1 (cols 7..8) and values in row 2
            assertTrue(fmt.formatCellValue(sheet.getRow(0).getCell(7)).contains("04-08-2026"));
            assertEquals("ATTENDED\nYES / NO", fmt.formatCellValue(sheet.getRow(1).getCell(7)));
            assertEquals("NO OF\nPROBLEMS\nSOLVED", fmt.formatCellValue(sheet.getRow(1).getCell(8)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(2).getCell(7)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(2).getCell(8)));
        }
    }

    private byte[] runContestAndDownload(
            byte[] workbookBytes,
            long contestId,
            String contestName,
            String contestDate
    ) throws Exception {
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
        assertTrue(Files.isDirectory(tempRoot.resolve(jobId)));

        String body = """
                {"contestId": %d, "contestName": "%s", "contestDate": "%s"}
                """.formatted(contestId, contestName, contestDate);

        MvcResult startRes = mockMvc.perform(post("/api/jobs/" + jobId + "/codeforces/contest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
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

        MvcResult downloadRes = mockMvc.perform(get("/api/jobs/" + jobId + "/download/" + taskId)
                        .param("filename", "students.xlsx"))
                .andExpect(status().isOk())
                .andReturn();

        // Isolated temp directory must be deleted immediately after download
        assertFalse(Files.exists(tempRoot.resolve(jobId)));

        // Re-downloading after auto-delete should return 404
        mockMvc.perform(get("/api/jobs/" + jobId + "/download/" + taskId))
                .andExpect(status().isNotFound());

        return downloadRes.getResponse().getContentAsByteArray();
    }

    private byte[] buildStandardWorkbook(List<List<String>> rows) throws Exception {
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
