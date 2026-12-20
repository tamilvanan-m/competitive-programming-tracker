package com.cptracker;

import com.cptracker.model.CellStatus;
import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.service.ExcelWriterService;
import com.cptracker.service.UploadRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.apache.poi.ss.usermodel.Cell;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerMultiContestTests {

    @TempDir
    static Path tempRoot;

    private static HttpServer mockCfServer;
    private static int mockPort;
    private static final AtomicInteger userStatusCalls = new AtomicInteger();
    private static final AtomicBoolean blockContest2202 = new AtomicBoolean(false);

    @BeforeAll
    static void startServer() throws Exception {
        mockCfServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPort = mockCfServer.getAddress().getPort();

        mockCfServer.createContext("/api/user.status", exchange -> {
            userStatusCalls.incrementAndGet();
            String query = exchange.getRequestURI().getQuery();
            String json;
            if (query != null && query.contains("handle=multi_u1")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"contestId": 2202, "creationTimeSeconds": 1754500000, "verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2202, "index": "A", "name": "Two"}},
                            {"contestId": 2201, "creationTimeSeconds": 1754400000, "verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2201, "index": "A", "name": "One"}},
                            {"contestId": 2201, "creationTimeSeconds": 1754400100, "verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2201, "index": "B", "name": "OneB"}},
                            {"contestId": 2000, "creationTimeSeconds": 1754200000, "verdict": "WRONG_ANSWER", "author": {"participantType": "PRACTICE"}, "problem": {"contestId": 2000, "index": "A", "name": "Old"}}
                          ]
                        }
                        """;
            } else {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"creationTimeSeconds": 1754200000, "verdict": "OK", "author": {"participantType": "PRACTICE"}, "problem": {"contestId": 2000, "index": "A", "name": "Old"}}
                          ]
                        }
                        """;
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCfServer.createContext("/api/contest.status", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            int code = 200;
            String json;
            if (query != null && query.contains("contestId=2202") && blockContest2202.get()) {
                code = 429;
                json = """
                        {"status": "FAILED", "comment": "Call limit exceeded"}
                        """;
            } else if (query != null && query.contains("contestId=2202") && query.contains("handle=multi_u1")) {
                json = """
                        {
                          "status": "OK",
                          "result": [
                            {"verdict": "OK", "author": {"participantType": "CONTESTANT"}, "problem": {"contestId": 2202, "index": "A", "name": "Two"}}
                          ]
                        }
                        """;
            } else {
                json = """
                        {"status": "OK", "result": []}
                        """;
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        mockCfServer.start();
    }

    @AfterAll
    static void stopServer() {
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
    private ExcelWriterService excelWriterService;

    @Autowired
    private UploadRateLimiter uploadRateLimiter;

    @BeforeEach
    void resetState() {
        uploadRateLimiter.reset();
        userStatusCalls.set(0);
        blockContest2202.set(false);
    }

    @Test
    void fetchesStudentOnceAcrossMultipleContestsAndOrdersExcelColumns() throws Exception {
        byte[] workbookBytes = buildSimpleCfWorkbook();
        String jobId = uploadCfWorkbook(workbookBytes);

        // Deliberately send contests out of chronological order; backend must sort by startTimeSeconds ascending
        String body = """
                {
                  "contests": [
                    {
                      "platform": "Codeforces",
                      "contestCode": "2202",
                      "contestTitle": "Round Two Very Very Long Contest Title That Exceeds Sixty Characters Easily",
                      "contestDate": "2026-08-06",
                      "startTimeSeconds": 1754490000,
                      "endTimeSeconds": 1754497200,
                      "startIst": "06-08-2026 20:05 IST",
                      "endIst": ""
                    },
                    {
                      "platform": "Codeforces",
                      "contestCode": "2201",
                      "contestTitle": "Round One",
                      "contestDate": "2026-08-05",
                      "startTimeSeconds": 1754390000,
                      "endTimeSeconds": 1754397200,
                      "startIst": "05-08-2026 20:05 IST",
                      "endIst": ""
                    }
                  ]
                }
                """;

        MvcResult started = mockMvc.perform(post("/api/jobs/" + jobId + "/contests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn();

        JsonNode root = objectMapper.readTree(started.getResponse().getContentAsString());
        String taskId = root.path("tasks").path("Codeforces").path("taskId").asText();
        JsonNode completed = pollUntilCompleted(taskId);

        assertEquals(2, completed.path("contestsTotal").asInt());
        assertEquals(2, completed.path("contestsProcessed").asInt());
        // Exactly 1 user.status request per student across 2 contests!
        assertEquals(2, userStatusCalls.get());

        // Download and inspect ordered headers + truncation comment
        MvcResult dl = mockMvc.perform(get("/api/jobs/" + jobId + "/download/" + taskId))
                .andExpect(status().isOk())
                .andReturn();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(dl.getResponse().getContentAsByteArray()))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("05-08-2026 Round One - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(3)));
            assertEquals("05-08-2026 Round One - Solved", fmt.formatCellValue(sheet.getRow(0).getCell(4)));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(4)));
            assertEquals("No", fmt.formatCellValue(sheet.getRow(2).getCell(3)));
            assertEquals("NA", fmt.formatCellValue(sheet.getRow(2).getCell(4)));

            Cell longAttended = sheet.getRow(0).getCell(5);
            String shortHeader = fmt.formatCellValue(longAttended);
            assertTrue(shortHeader.length() <= 60, "Header should be truncated to <= 60 chars: " + shortHeader);
            assertTrue(shortHeader.contains("…"), "Truncated header should include ellipsis: " + shortHeader);
            assertNotNull(longAttended.getCellComment(), "Truncated header must keep full text in a comment");
            assertTrue(longAttended.getCellComment().getString().getString().contains("Exceeds Sixty Characters Easily"));
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("1", fmt.formatCellValue(sheet.getRow(1).getCell(6)));
        }
    }

    @Test
    void enforcesMaxTenPerPlatformAndMaxTwentyTotal() throws Exception {
        byte[] workbookBytes = buildSimpleCfWorkbook();
        String jobId = uploadCfWorkbook(workbookBytes);

        List<Map<String, Object>> elevenCf = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            elevenCf.add(Map.of(
                    "platform", "Codeforces",
                    "contestCode", String.valueOf(3000 + i),
                    "contestTitle", "Contest " + i,
                    "contestDate", "2026-08-05",
                    "startTimeSeconds", 1754390000L + i * 100
            ));
        }

        mockMvc.perform(post("/api/jobs/" + jobId + "/contests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("contests", elevenCf))))
                .andExpect(status().isBadRequest());

        // 8 CF + 8 LC + 5 CC = 21 > 20 total
        List<Map<String, Object>> twentyOneTotal = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            twentyOneTotal.add(Map.of(
                    "platform", "Codeforces",
                    "contestCode", "cf-" + i,
                    "contestTitle", "CF " + i,
                    "contestDate", "2026-08-05",
                    "startTimeSeconds", 1754390000L + i
            ));
            twentyOneTotal.add(Map.of(
                    "platform", "LeetCode",
                    "contestCode", "lc-" + i,
                    "contestTitle", "LC " + i,
                    "contestDate", "2026-08-05",
                    "startTimeSeconds", 1754390000L + i
            ));
        }
        for (int i = 1; i <= 5; i++) {
            twentyOneTotal.add(Map.of(
                    "platform", "CodeChef",
                    "contestCode", "cc-" + i,
                    "contestTitle", "CC " + i,
                    "contestDate", "2026-08-05",
                    "startTimeSeconds", 1754390000L + i
            ));
        }
        mockMvc.perform(post("/api/jobs/" + jobId + "/contests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("contests", twentyOneTotal))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void detectsDuplicateHeaderSkipsByDefaultOverwritesOnRequestAndWritesPending() throws Exception {
        Path file = tempRoot.resolve("dup_test.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Codeforces");
            Row h = sheet.createRow(0);
            h.createCell(0).setCellValue("Register Number");
            h.createCell(1).setCellValue("Name");
            h.createCell(2).setCellValue("Codeforces ID");
            h.createCell(3).setCellValue("05-08-2026 Round One - Attended");
            h.createCell(4).setCellValue("05-08-2026 Round One - Solved");

            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("24DEMO001");
            r1.createCell(1).setCellValue("Student One");
            r1.createCell(2).setCellValue("multi_u1");
            r1.createCell(3).setCellValue("OldYes");
            r1.createCell(4).setCellValue("9");
            wb.write(out);
            Files.write(file, out.toByteArray());
        }

        ContestSelection dup = new ContestSelection("Codeforces", "2201", "Round One", "2026-08-05", 100L, 200L, "", "");
        ContestSelection fresh = new ContestSelection("Codeforces", "2202", "Round Two", "2026-08-06", 300L, 400L, "", "");
        ContestStudentResult rDup = new ContestStudentResult("24DEMO001", "Student One", "multi_u1", "Yes", "2", "ok");
        ContestStudentResult rPending = new ContestStudentResult(
                "24DEMO001", "Student One", "multi_u1", "Pending", "Pending",
                CellStatus.INCOMPLETE, "Pending", "Results not finalized"
        );
        FetchTaskStatus task = new FetchTaskStatus(
                "t1", "j1", "Codeforces", "CONTEST", "COMPLETED",
                1, 0, 0, 1, "Done",
                2201L, "2 contests", "2026-08-05", "",
                List.of(rDup), null,
                List.of(dup, fresh), 2, 2,
                Map.of("2201", List.of(rDup), "2202", List.of(rPending))
        );

        List<ExcelWriterService.DuplicateHeaderInfo> found = excelWriterService.findDuplicateContests(file, "Codeforces", task);
        assertEquals(1, found.size());
        assertEquals("05-08-2026 Round One - Attended", found.get(0).attendedHeader());

        // Default skip preserves OldYes/9 and appends Round Two with "Pending"
        ExcelWriterService.WriteOutcome skipped = excelWriterService.writeResultsWithReport(file, "Codeforces", task, "skip");
        assertEquals(1, skipped.skippedContests().size());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(skipped.bytes()))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("OldYes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("9", fmt.formatCellValue(sheet.getRow(1).getCell(4)));
            assertEquals("06-08-2026 Round Two - Attended", fmt.formatCellValue(sheet.getRow(0).getCell(5)));
            assertEquals("Pending", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
            assertEquals("Pending", fmt.formatCellValue(sheet.getRow(1).getCell(6)));
        }

        // Overwrite replaces cols 3 & 4 in place without duplicating columns
        ExcelWriterService.WriteOutcome overwritten = excelWriterService.writeResultsWithReport(file, "Codeforces", task, "overwrite");
        assertTrue(overwritten.skippedContests().isEmpty());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(overwritten.bytes()))) {
            Sheet sheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("Yes", fmt.formatCellValue(sheet.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(sheet.getRow(1).getCell(4)));
            assertEquals("Pending", fmt.formatCellValue(sheet.getRow(1).getCell(5)));
        }
    }

    private String uploadCfWorkbook(byte[] bytes) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "batch.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                bytes
        );
        MvcResult res = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("jobId").asText();
    }

    private byte[] buildSimpleCfWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Codeforces");
            Row h = sheet.createRow(0);
            h.createCell(0).setCellValue("Register Number");
            h.createCell(1).setCellValue("Name");
            h.createCell(2).setCellValue("Codeforces ID");

            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("24DEMO001");
            r1.createCell(1).setCellValue("Student One");
            r1.createCell(2).setCellValue("multi_u1");

            Row r2 = sheet.createRow(2);
            r2.createCell(0).setCellValue("24DEMO002");
            r2.createCell(1).setCellValue("Student Two");
            r2.createCell(2).setCellValue("multi_u2");

            wb.write(out);
            return out.toByteArray();
        }
    }

    private JsonNode pollUntilCompleted(String taskId) throws Exception {
        for (int i = 0; i < 60; i++) {
            MvcResult res = mockMvc.perform(get("/api/progress/" + taskId))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
            if ("COMPLETED".equals(node.path("status").asText())) {
                return node;
            }
            if ("FAILED".equals(node.path("status").asText())) {
                throw new AssertionError("Task failed: " + node.toPrettyString());
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Task timed out: " + taskId);
    }
}
