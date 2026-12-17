package com.cptracker;

import com.cptracker.service.UploadRateLimiter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TrackerPhase1Tests {

    @TempDir
    static Path tempRoot;

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("tracker.temp-dir", () -> tempRoot.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UploadRateLimiter rateLimiter;

    @BeforeEach
    void resetRateLimiter() {
        rateLimiter.reset();
    }

    @Test
    void uploadValidMultiSheetMatchesByRegisterNumberAndWarnsOnNameMismatch() throws Exception {
        byte[] xlsx = buildWorkbook(
                new SheetSpec("Codeforces", List.of("Register Number", "Name", "Username"), List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_cf_1"),
                        List.of("24DEMO002", "Sample Student Two", "")
                )),
                new SheetSpec("LeetCode", List.of("Register Number", "Name", "Username"), List.of(
                        List.of("24DEMO001", "Sample Student 1", "demo_lc_1")
                ))
        );

        MockMultipartFile file = new MockMultipartFile(
                "file", "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );

        MvcResult result = mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces")
                        .param("platforms", "LeetCode"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.students", hasSize(2)))
                .andExpect(jsonPath("$.students[0].registerNumber").value("24DEMO001"))
                .andExpect(jsonPath("$.students[0].usernames.Codeforces").value("demo_cf_1"))
                .andExpect(jsonPath("$.students[0].usernames.LeetCode").value("demo_lc_1"))
                .andExpect(jsonPath("$.warnings[0]", containsString("no Username")))
                .andExpect(jsonPath("$.warnings[1]", containsString("Name mismatch")))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        String jobId = com.jayway.jsonpath.JsonPath.read(body, "$.jobId");
        assertTrue(Files.isDirectory(tempRoot.resolve(jobId)));

        mockMvc.perform(delete("/api/jobs/" + jobId))
                .andExpect(status().isOk());
        assertFalse(Files.exists(tempRoot.resolve(jobId)));
    }

    @Test
    void rejectsNonXlsxFile() throws Exception {
        MockMultipartFile csv = new MockMultipartFile(
                "file", "students.csv", "text/csv",
                "Register Number,Name,Username\n24DEMO001,Sample Student One,demo_cf_1\n".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/upload")
                        .file(csv)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString(".xlsx")));
    }

    @Test
    void rejectsMissingRequiredColumnsWithClearMessage() throws Exception {
        byte[] xlsx = buildWorkbook(
                new SheetSpec("Codeforces", List.of("RegNo", "Name", "Handle"), List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_cf_1")
                ))
        );

        MockMultipartFile file = new MockMultipartFile(
                "file", "bad_cols.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );

        mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("missing required column(s)")));
    }

    @Test
    void rejectsMoreThan200RowsInSheet() throws Exception {
        List<List<String>> rows = new java.util.ArrayList<>();
        for (int i = 1; i <= 201; i++) {
            rows.add(List.of("24DEMO" + i, "Dummy Student " + i, "demo_user_" + i));
        }
        byte[] xlsx = buildWorkbook(
                new SheetSpec("Codeforces", List.of("Register Number", "Name", "Username"), rows)
        );

        MockMultipartFile file = new MockMultipartFile(
                "file", "too_many.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );

        mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("maximum of 200")));
    }

    @Test
    void enforcesUploadRateLimitOfFivePerMinute() throws Exception {
        byte[] xlsx = buildWorkbook(
                new SheetSpec("Codeforces", List.of("Register Number", "Name", "Username"), List.of(
                        List.of("24DEMO001", "Sample Student One", "demo_cf_1")
                ))
        );

        for (int i = 0; i < 5; i++) {
            MockMultipartFile file = new MockMultipartFile(
                    "file", "students.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
            );
            mockMvc.perform(multipart("/api/upload")
                            .file(file)
                            .param("platforms", "Codeforces"))
                    .andExpect(status().isOk());
        }

        MockMultipartFile sixth = new MockMultipartFile(
                "file", "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );
        mockMvc.perform(multipart("/api/upload")
                        .file(sixth)
                        .param("platforms", "Codeforces"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error", containsString("Upload limit reached")));
    }

    @Test
    void sampleTemplateDownloadsValidXlsx() throws Exception {
        mockMvc.perform(get("/api/sample-template"))
                .andExpect(status().isOk());
    }

    @Test
    void parsesCollegeSheetWithRow1ContestHeadersRow2ColumnsAndSummaryFooter() throws Exception {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("INDEX");

            Sheet codechef = wb.createSheet("CODECHEF");
            Row r0 = codechef.createRow(0);
            r0.createCell(5).setCellValue("DATE: 11.11.2026 \nStarters 264");

            Row r1 = codechef.createRow(1);
            r1.createCell(0).setCellValue("S. NO");
            r1.createCell(1).setCellValue("REG NUMBER");
            r1.createCell(2).setCellValue("NAME");
            r1.createCell(3).setCellValue("CODECHEF PROFILE LINK");
            r1.createCell(4).setCellValue("CODECHEF  ID");

            Row s1 = codechef.createRow(2);
            s1.createCell(0).setCellValue(1);
            s1.createCell(1).setCellValue("24DEMO001");
            s1.createCell(2).setCellValue("Sample Student One");
            s1.createCell(3).setCellValue("https://www.codechef.com/users/demo_cc_1");
            s1.createCell(4).setCellValue("demo_cc_1");

            Row footer1 = codechef.createRow(3);
            footer1.createCell(4).setCellValue("ATTENDED");
            Row footer2 = codechef.createRow(4);
            footer2.createCell(4).setCellValue("TOTAL");
            Row stray = codechef.createRow(5);
            stray.createCell(2).setCellValue(1);

            wb.write(out);
            xlsx = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file", "college_sample.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx
        );

        mockMvc.perform(multipart("/api/upload")
                        .file(file)
                        .param("platforms", "CodeChef"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.students", hasSize(1)))
                .andExpect(jsonPath("$.students[0].registerNumber").value("24DEMO001"))
                .andExpect(jsonPath("$.students[0].displayName").value("Sample Student One"))
                .andExpect(jsonPath("$.students[0].usernames.CodeChef").value("demo_cc_1"));
    }

    private byte[] buildWorkbook(SheetSpec... specs) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (SheetSpec spec : specs) {
                Sheet sheet = wb.createSheet(spec.name());
                Row header = sheet.createRow(0);
                for (int c = 0; c < spec.headers().size(); c++) {
                    header.createCell(c).setCellValue(spec.headers().get(c));
                }
                for (int r = 0; r < spec.rows().size(); r++) {
                    Row row = sheet.createRow(r + 1);
                    List<String> values = spec.rows().get(r);
                    for (int c = 0; c < values.size(); c++) {
                        row.createCell(c).setCellValue(values.get(c));
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private record SheetSpec(String name, List<String> headers, List<List<String>> rows) {
    }
}
