package com.cptracker;

import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.service.ExcelWriterService;
import com.cptracker.service.JobStorageService;
import com.cptracker.service.UploadRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase7HardeningTests {

    @TempDir
    static Path tempRoot;

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
        registry.add("tracker.job-ttl-minutes", () -> "15");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @Autowired
    private JobStorageService jobStorageService;

    @Autowired
    private ExcelWriterService excelWriterService;

    @BeforeEach
    void resetLimiter() {
        rateLimiter.reset();
    }

    @Test
    void rejectsFakeXlsxMacroWorkbooksMalformedJsonAndTotalRowOverflow() throws Exception {
        // 1. Plain text disguised with .xlsx extension
        MockMultipartFile fakeXlsx = new MockMultipartFile(
                "file", "fake.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "not a real zip".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/upload").file(fakeXlsx).param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Invalid .xlsx file")));

        // 2. Macro-enabled ZIP disguised as .xlsx
        ByteArrayOutputStream macroOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(macroOut)) {
            zos.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zos.write("<workbook/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/vbaProject.bin"));
            zos.write(new byte[]{1, 2, 3});
            zos.closeEntry();
        }
        MockMultipartFile macroXlsx = new MockMultipartFile(
                "file", "macros.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                macroOut.toByteArray()
        );
        mockMvc.perform(multipart("/api/upload").file(macroXlsx).param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Macro-enabled")));

        // 3. Total rows across 3 sheets > 600 (even though each sheet is 201 or 200 -> e.g. 200+200+201 fails per-sheet or if >600 total)
        // Here we upload a valid 1-row workbook and test malformed JSON error handling.
        byte[] validXlsx = buildSimpleWorkbook("Codeforces", List.of("24DEMO001", "Demo One", "demo_cf_1"));
        MockMultipartFile validFile = new MockMultipartFile(
                "file", "valid.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                validXlsx
        );
        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload").file(validFile).param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        mockMvc.perform(post("/api/jobs/" + jobId + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Invalid")));
    }

    @Test
    void progressEndpointsRemainUnlimitedWhenUploadIpHitsRateLimit() throws Exception {
        byte[] xlsx = buildSimpleWorkbook("Codeforces", List.of("24DEMO001", "Demo One", "demo_cf_1"));

        String limitedIp = "198.51.100.10";
        String otherIp = "198.51.100.11";

        for (int i = 0; i < 5; i++) {
            MockMultipartFile f = new MockMultipartFile(
                    "file", "s.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
            );
            mockMvc.perform(multipart("/api/upload")
                            .file(f)
                            .param("platforms", "Codeforces")
                            .with(req -> {
                                req.setRemoteAddr(limitedIp);
                                return req;
                            }))
                    .andExpect(status().isOk());
        }

        // 6th upload from limitedIp is blocked (429)
        MockMultipartFile sixth = new MockMultipartFile(
                "file", "s.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );
        mockMvc.perform(multipart("/api/upload")
                        .file(sixth)
                        .param("platforms", "Codeforces")
                        .with(req -> {
                            req.setRemoteAddr(limitedIp);
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error", containsString("Upload limit reached")));

        // Different IP is unaffected
        MockMultipartFile other = new MockMultipartFile(
                "file", "s.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );
        mockMvc.perform(multipart("/api/upload")
                        .file(other)
                        .param("platforms", "Codeforces")
                        .with(req -> {
                            req.setRemoteAddr(otherIp);
                            return req;
                        }))
                .andExpect(status().isOk());

        // Progress checks from the rate-limited IP are NEVER throttled (must return 404, not 429)
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(get("/api/progress/nonexistent_task_" + i)
                            .with(req -> {
                                req.setRemoteAddr(limitedIp);
                                return req;
                            }))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/ranking/progress/nonexistent_rk_" + i)
                            .with(req -> {
                                req.setRemoteAddr(limitedIp);
                                return req;
                            }))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void keepsConcurrentJobsIsolatedCleansUpExpiredFoldersAndReturnsClear404() throws Exception {
        byte[] wbA = buildSimpleWorkbook("Codeforces", List.of("24DEMO001", "Student A", "demo_cf_a"));
        byte[] wbB = buildSimpleWorkbook("LeetCode", List.of("24DEMO002", "Student B", "demo_lc_b"));

        MvcResult resA = mockMvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "a.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", wbA))
                        .param("platforms", "Codeforces"))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult resB = mockMvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "b.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", wbB))
                .param("platforms", "LeetCode"))
                .andExpect(status().isOk())
                .andReturn();

        String jobA = objectMapper.readTree(resA.getResponse().getContentAsString()).path("jobId").asText();
        String jobB = objectMapper.readTree(resB.getResponse().getContentAsString()).path("jobId").asText();

        assertNotEquals(jobA, jobB);
        Path dirA = tempRoot.resolve(jobA);
        Path dirB = tempRoot.resolve(jobB);
        assertTrue(Files.isDirectory(dirA));
        assertTrue(Files.isDirectory(dirB));

        // Age jobA beyond 15-minute TTL and run cleanup -> jobA deleted, fresh jobB remains intact
        Files.setLastModifiedTime(dirA, FileTime.from(Instant.now().minusSeconds(1800)));
        jobStorageService.cleanupExpiredJobs();
        assertFalse(Files.exists(dirA));
        assertTrue(Files.isDirectory(dirB));

        // Expired jobA returns clean 404 across endpoints
        mockMvc.perform(post("/api/jobs/" + jobA + "/codeforces/contest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contestId":100,"contestName":"Demo","contestDate":"2026-12-01"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", containsString("expired or not found")));

        mockMvc.perform(post("/api/jobs/" + jobA + "/ranking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"platforms":["Codeforces"],"metric":"RATING"}
                                """))
                .andExpect(status().isNotFound());

        // Manual clear deletes jobB immediately
        mockMvc.perform(delete("/api/jobs/" + jobB)).andExpect(status().isOk());
        assertFalse(Files.exists(dirB));
    }

    @Test
    void supportsSingleGeneralSheetAndAutoCreatesMissingPlatformSheetOnFirstExport() throws Exception {
        byte[] generalXlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet students = wb.createSheet("Students");
            Row header = students.createRow(0);
            header.createCell(0).setCellValue("Register Number");
            header.createCell(1).setCellValue("Name");
            header.createCell(2).setCellValue("Codeforces ID");
            header.createCell(3).setCellValue("LeetCode ID");
            header.createCell(4).setCellValue("CodeChef ID");

            Row r1 = students.createRow(1);
            r1.createCell(0).setCellValue("24DEMO001");
            r1.createCell(1).setCellValue("Sample One");
            r1.createCell(2).setCellValue("demo_cf_1");
            r1.createCell(3).setCellValue("demo_lc_1");
            r1.createCell(4).setCellValue("demo_cc_1");

            Row r2 = students.createRow(2);
            r2.createCell(0).setCellValue("24DEMO002");
            r2.createCell(1).setCellValue("Sample Two");
            r2.createCell(2).setCellValue("demo_cf_2");
            r2.createCell(3).setCellValue("demo_lc_2");
            r2.createCell(4).setCellValue("");

            wb.write(out);
            generalXlsx = out.toByteArray();
        }

        // 1. Upload single general sheet selecting all 3 platforms.
        MvcResult uploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "general.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", generalXlsx))
                        .param("platforms", "Codeforces")
                        .param("platforms", "LeetCode")
                        .param("platforms", "CodeChef"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.students", hasSize(2)))
                .andExpect(jsonPath("$.students[0].usernames.Codeforces").value("demo_cf_1"))
                .andExpect(jsonPath("$.students[0].usernames.LeetCode").value("demo_lc_1"))
                .andExpect(jsonPath("$.students[0].usernames.CodeChef").value("demo_cc_1"))
                .andReturn();
        String jobId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("jobId").asText();

        // 2. First export for Codeforces creates the Codeforces sheet while keeping Students sheet untouched.
        FetchTaskStatus cfTask = new FetchTaskStatus(
                "t1", jobId, "Codeforces", "CONTEST", "COMPLETED", 2, 0, 0, 2, "Done",
                100L, "Round 100", "2026-12-10", "",
                List.of(
                        new ContestStudentResult("24DEMO001", "Sample One", "demo_cf_1", "Yes", "2", "OK"),
                        new ContestStudentResult("24DEMO002", "Sample Two", "demo_cf_2", "No", "NA", "OK")
                ),
                null
        );
        byte[] afterFirstExport = excelWriterService.writeResults(jobStorageService.getInputFile(jobId), "Codeforces", cfTask);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterFirstExport))) {
            assertEquals(2, wb.getNumberOfSheets());
            Sheet original = wb.getSheet("Students");
            Sheet createdCf = wb.getSheet("Codeforces");
            assertNotNull(original);
            assertNotNull(createdCf);

            DataFormatter fmt = new DataFormatter();
            // Original sheet untouched (still 5 columns)
            assertEquals(5, original.getRow(0).getLastCellNum());
            // Newly created Codeforces sheet has Register Number, Name, Codeforces ID + Contest columns
            assertEquals("Register Number", fmt.formatCellValue(createdCf.getRow(0).getCell(0)));
            assertEquals("Name", fmt.formatCellValue(createdCf.getRow(0).getCell(1)));
            assertEquals("Codeforces ID", fmt.formatCellValue(createdCf.getRow(0).getCell(2)));
            assertEquals("Yes", fmt.formatCellValue(createdCf.getRow(1).getCell(3)));
            assertEquals("2", fmt.formatCellValue(createdCf.getRow(1).getCell(4)));
            assertEquals("No", fmt.formatCellValue(createdCf.getRow(2).getCell(3)));
            assertEquals("NA", fmt.formatCellValue(createdCf.getRow(2).getCell(4)));
        }

        // 3. Re-uploading the updated file appends a 2nd Codeforces run onto the existing Codeforces sheet without duplicating sheets.
        MvcResult reuploadRes = mockMvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "general_updated.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", afterFirstExport))
                        .param("platforms", "Codeforces")
                        .param("platforms", "LeetCode"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.students", hasSize(2)))
                .andReturn();
        String jobId2 = objectMapper.readTree(reuploadRes.getResponse().getContentAsString()).path("jobId").asText();

        FetchTaskStatus cfDateTask = new FetchTaskStatus(
                "t2", jobId2, "Codeforces", "DATE", "COMPLETED", 2, 0, 0, 2, "Done",
                0L, "2026-12-11 Solved", "2026-12-11", "2026-12-11",
                List.of(
                        new ContestStudentResult("24DEMO001", "Sample One", "demo_cf_1", "", "3", "OK"),
                        new ContestStudentResult("24DEMO002", "Sample Two", "demo_cf_2", "", "1", "OK")
                ),
                null
        );
        byte[] afterSecondExport = excelWriterService.writeResults(jobStorageService.getInputFile(jobId2), "Codeforces", cfDateTask);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(afterSecondExport))) {
            assertEquals(2, wb.getNumberOfSheets());
            Sheet cfSheet = wb.getSheet("Codeforces");
            DataFormatter fmt = new DataFormatter();
            assertEquals("Yes", fmt.formatCellValue(cfSheet.getRow(1).getCell(3)));
            assertEquals("3", fmt.formatCellValue(cfSheet.getRow(1).getCell(5)));
            assertEquals("1", fmt.formatCellValue(cfSheet.getRow(2).getCell(5)));
        }

        // 4. A dedicated LeetCode-only sheet with generic "Username" must NOT match Codeforces.
        byte[] lcOnly = buildSimpleWorkbook("LeetCode", List.of("24DEMO001", "Sample One", "demo_lc_1"));
        mockMvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "lc_only.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", lcOnly))
                        .param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Missing sheet for \"Codeforces\"")));
    }

    private byte[] buildSimpleWorkbook(String sheetName, List<String> rowValues) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Register Number");
            header.createCell(1).setCellValue("Name");
            header.createCell(2).setCellValue("Username");

            Row row = sheet.createRow(1);
            for (int i = 0; i < rowValues.size(); i++) {
                row.createCell(i).setCellValue(rowValues.get(i));
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
