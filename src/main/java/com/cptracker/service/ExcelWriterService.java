package com.cptracker.service;

import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.RankingResult;
import com.cptracker.model.RankingRow;
import com.cptracker.service.RankingService;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Appends fetched results into the first empty columns from left to right without overwriting existing data.
 */
@Service
public class ExcelWriterService {

    private static final Logger log = LoggerFactory.getLogger(ExcelWriterService.class);

    private static final String DEFAULT_FONT_NAME = ExcelResultStyles.FONT_NAME;
    private static final short DEFAULT_FONT_SIZE = (short) ExcelResultStyles.FONT_SIZE_PT;
    private static final int MAX_HEADER_LENGTH = 60;
    // Compact column widths matching the reference tracking sheet (1/256th of a character width)
    private static final int RESULT_COL_WIDTH = Math.round(17.88f * 256);   // ~17.88 chars (Contest, Date, Date Range, Ranking metrics)
    private static final int RANK_COL_WIDTH = Math.round(7.75f * 256);      // ~7.75 chars
    private static final int REG_NO_COL_WIDTH = Math.round(18.75f * 256);   // ~18.75 chars
    private static final int NAME_COL_WIDTH = Math.round(26.75f * 256);     // ~26.75 chars
    private static final int HANDLE_COL_WIDTH = 22 * 256;                   // 22 chars
    private static final DateTimeFormatter DOT_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DD_MM_YYYY_FORMAT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final ExcelParserService excelParserService;

    public ExcelWriterService(ExcelParserService excelParserService) {
        this.excelParserService = excelParserService;
    }

    /**
     * Metadata describing a contest whose header already exists on the target sheet.
     */
    public record DuplicateHeaderInfo(
            String platform,
            String contestKey,
            String contestTitle,
            String attendedHeader,
            String solvedHeader,
            int existingColIndex
    ) {
    }

    /**
     * Workbook bytes together with contest names skipped because matching headers already existed.
     */
    public record WriteOutcome(byte[] bytes, List<String> skippedContests) {
    }

    /**
     * Detects contest headers in this task that already exist on the platform sheet.
     */
    public List<DuplicateHeaderInfo> findDuplicateContests(
            Path inputFile,
            String platform,
            FetchTaskStatus task
    ) throws IOException {
        return findDuplicateContestsAcrossTasks(inputFile, List.of(new PlatformTaskPair(platform, task)));
    }

    /**
     * Detects duplicate contest headers across one or more platform tasks against the same workbook.
     * Tolerant: reads only the header rows, handles merged/empty cells, and falls back to an empty list
     * if a sheet header cannot be read so downloads are never blocked.
     */
    public List<DuplicateHeaderInfo> findDuplicateContestsAcrossTasks(
            Path inputFile,
            List<PlatformTaskPair> pairs
    ) {
        List<DuplicateHeaderInfo> duplicates = new ArrayList<>();
        long heapBeforeOpen = heapUsedMb();
        try (OPCPackage pkg = OPCPackage.open(inputFile.toFile(), PackageAccess.READ);
             XSSFWorkbook workbook = new XSSFWorkbook(pkg)) {
            log.info("Excel header check opened: heapBeforeOpen={} MB, heapAfterOpen={} MB",
                    heapBeforeOpen, heapUsedMb());
            DataFormatter formatter = new DataFormatter();
            for (PlatformTaskPair pair : pairs) {
                FetchTaskStatus task = pair.task();
                if (!"CONTEST".equalsIgnoreCase(task.featureType())) {
                    continue;
                }
                List<ContestSelection> contests = resolveOrderedContests(pair.platform(), task);
                if (contests.isEmpty()) {
                    continue;
                }
                try {
                    ExcelParserService.PlatformSheetSource source = excelParserService.resolvePlatformSource(
                            workbook, pair.platform(), formatter
                    );
                    if (source.fromGeneralSheet()) {
                        continue;
                    }
                    Sheet sheet = source.sheet();
                    int headerRowIdx = source.header().rowIndex();
                    for (ContestSelection contest : contests) {
                        ContestHeaderSpec spec = formatContestHeaders(contest.contestDate(), contest.displayTitle());
                        int existingCol = findExistingContestColumn(sheet, headerRowIdx, spec, formatter);
                        if (existingCol >= 0) {
                            duplicates.add(new DuplicateHeaderInfo(
                                    pair.platform(),
                                    contest.contestKey(),
                                    contest.displayTitle(),
                                    spec.fullAttended(),
                                    spec.fullSolved(),
                                    existingCol
                            ));
                        }
                    }
                } catch (Exception ex) {
                    log.warn("Header check skipped for platform {} ({}); falling back to appending new columns",
                            pair.platform(), ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.warn("Could not inspect workbook headers ({}); falling back to appending new columns", ex.getMessage());
            return List.of();
        }
        log.info("Excel header check closed: duplicates={}, heapAfterClose={} MB",
                duplicates.size(), heapUsedMb());
        return duplicates;
    }

    public record PlatformTaskPair(String platform, FetchTaskStatus task) {
    }

    /**
     * Writes Contest (2 columns per contest) or Date/Date Range (1 column) results into the first empty column(s).
     * Duplicate contest headers are skipped by default.
     */
    public byte[] writeResults(Path inputFile, String platform, FetchTaskStatus task) throws IOException {
        return writeResultsWithReport(inputFile, platform, task, "skip").bytes();
    }

    /**
     * Writes results for one platform task and handles duplicate contest headers ("skip" or "overwrite").
     */
    public WriteOutcome writeResultsWithReport(
            Path inputFile,
            String platform,
            FetchTaskStatus task,
            String duplicateAction
    ) throws IOException {
        return writeMultipleTasksWithReport(inputFile, List.of(new PlatformTaskPair(platform, task)), duplicateAction);
    }

    /**
     * File-backed workbook write outcome so the controller can stream the response
     * after the workbook has been completely closed and released from heap.
     */
    public record FileWriteOutcome(Path tempFile, long contentLength, List<String> skippedContests) {
    }

    private static long heapUsedMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
    }

    /**
     * Writes one or more platform tasks into their respective sheets in a single workbook.
     */
    public WriteOutcome writeMultipleTasksWithReport(
            Path inputFile,
            List<PlatformTaskPair> pairs,
            String duplicateAction
    ) throws IOException {
        FileWriteOutcome fileOutcome = writeMultipleTasksToFile(inputFile, pairs, duplicateAction);
        try {
            byte[] bytes = Files.readAllBytes(fileOutcome.tempFile());
            return new WriteOutcome(bytes, fileOutcome.skippedContests());
        } finally {
            Files.deleteIfExists(fileOutcome.tempFile());
        }
    }

    /**
     * Single-pass write: copies inputFile to a temp working file, opens it ONCE in READ_WRITE mode
     * (never mutating inputFile), performs the duplicate-header check and result writes in the same
     * pass, writes the updated .xlsx to an output temp file, and closes/releases the workbook in
     * try-with-resources before returning so the HTTP response streams with zero workbook heap held.
     */
    public FileWriteOutcome writeMultipleTasksToFile(
            Path inputFile,
            List<PlatformTaskPair> pairs,
            String duplicateAction
    ) throws IOException {
        boolean overwriteDuplicates = "overwrite".equalsIgnoreCase(duplicateAction);
        List<String> skippedContests = new ArrayList<>();
        Path workingCopy = Files.createTempFile("cptracker-work-", ".xlsx");
        Path outputFile = Files.createTempFile("cptracker-out-", ".xlsx");
        boolean success = false;

        try {
            Files.copy(inputFile, workingCopy, StandardCopyOption.REPLACE_EXISTING);
            long heapBeforeOpen = heapUsedMb();
            log.info("Excel write start: inputSize={} KB, platforms={}, heapBeforeOpen={} MB",
                    Files.size(inputFile) / 1024L, pairs.size(), heapBeforeOpen);

            writeWorkbookInSinglePass(workingCopy, outputFile, pairs, overwriteDuplicates, skippedContests);

            long outputSize = Files.size(outputFile);
            log.info("Excel write complete (workbook closed & released): outputSize={} KB, skipped={}, heapAfterClose={} MB",
                    outputSize / 1024L, skippedContests.size(), heapUsedMb());
            success = true;
            return new FileWriteOutcome(outputFile, outputSize, List.copyOf(skippedContests));
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("Failed to open or write workbook: " + ex.getMessage(), ex);
        } finally {
            try {
                Files.deleteIfExists(workingCopy);
            } catch (IOException ignored) {
                log.debug("Could not delete temp working copy");
            }
            if (!success) {
                try {
                    Files.deleteIfExists(outputFile);
                } catch (IOException ignored) {
                    log.debug("Could not delete incomplete temp output file");
                }
            }
        }
    }

    /**
     * Kept in a separate method so OPCPackage and XSSFWorkbook local references leave the stack
     * frame immediately on return, before the controller begins streaming the HTTP response.
     */
    private void writeWorkbookInSinglePass(
            Path workingCopy,
            Path outputFile,
            List<PlatformTaskPair> pairs,
            boolean overwriteDuplicates,
            List<String> skippedContests
    ) throws Exception {
        try (OPCPackage pkg = OPCPackage.open(workingCopy.toFile(), PackageAccess.READ_WRITE);
             XSSFWorkbook workbook = new XSSFWorkbook(pkg);
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(outputFile))) {

            log.info("Excel workbook opened: heapAfterOpen={} MB", heapUsedMb());
            DataFormatter formatter = new DataFormatter();
            for (PlatformTaskPair pair : pairs) {
                writeSingleTaskIntoWorkbook(
                        workbook, pair.platform(), pair.task(), formatter, overwriteDuplicates, skippedContests
                );
            }
            log.info("Excel cells written (header check + write same pass): heapBeforeSerialize={} MB", heapUsedMb());
            workbook.write(out);
            out.flush();
            log.info("Excel workbook serialized to temp file: heapAfterSerialize={} MB", heapUsedMb());
        }
    }

    private void writeSingleTaskIntoWorkbook(
            XSSFWorkbook workbook,
            String platform,
            FetchTaskStatus task,
            DataFormatter formatter,
            boolean overwriteDuplicates,
            List<String> skippedContests
    ) {
        boolean isContest = "CONTEST".equalsIgnoreCase(task.featureType());
        ExcelParserService.PlatformSheetSource source = excelParserService.resolvePlatformSource(
                workbook, platform, formatter
        );

        Sheet sheet;
        ExcelParserService.HeaderMatch header;
        if (source.fromGeneralSheet()) {
            sheet = createPlatformSheetFromGeneral(workbook, platform, source, formatter);
            header = new ExcelParserService.HeaderMatch(
                    0, 0, 1, 2, List.of("Register Number", "Name", platform + " ID")
            );
        } else {
            sheet = source.sheet();
            header = source.header();
        }

        FontSpec dataFontSpec = new FontSpec(ExcelResultStyles.FONT_NAME, DEFAULT_FONT_SIZE);
        FontSpec headerFontSpec = new FontSpec(ExcelResultStyles.FONT_NAME, DEFAULT_FONT_SIZE);

        CellStyle yesStyle = createDataCellStyle(workbook, dataFontSpec, false, new byte[]{(byte) 0xB7, (byte) 0xE1, (byte) 0xCD});
        CellStyle noStyle = createDataCellStyle(workbook, dataFontSpec, false, new byte[]{(byte) 0xF4, (byte) 0xCC, (byte) 0xCC});
        CellStyle plainDataStyle = createDataCellStyle(workbook, dataFontSpec, false, null);
        CellStyle errorStyle = createErrorCellStyle(workbook, dataFontSpec);
        CellStyle incompleteStyle = errorStyle;

        int firstDataRow = header.rowIndex() + 1;
        int lastRow = sheet.getLastRowNum();

        if (isContest) {
            CellStyle headerStyle = createHeaderCellStyle(workbook, headerFontSpec);
            List<ContestSelection> contests = resolveOrderedContests(platform, task);
            Drawing<?> drawing = null;
            CreationHelper creationHelper = workbook.getCreationHelper();

            for (ContestSelection contest : contests) {
                ContestHeaderSpec spec = formatContestHeaders(contest.contestDate(), contest.displayTitle());
                int existingCol = source.fromGeneralSheet()
                        ? -1
                        : findExistingContestColumn(sheet, header.rowIndex(), spec, formatter);

                int startCol;
                if (existingCol >= 0) {
                    if (!overwriteDuplicates) {
                        skippedContests.add(platform + ": " + spec.fullLabel());
                        continue;
                    }
                    startCol = existingCol;
                } else {
                    startCol = findFirstEmptyColumns(sheet, 2, formatter);
                }

                if (spec.truncated() && drawing == null) {
                    drawing = sheet.createDrawingPatriarch();
                }
                writeContestHeaders(
                        workbook, sheet, header.rowIndex(), startCol,
                        spec, headerStyle, drawing, creationHelper
                );

                List<ContestStudentResult> contestResults = resolveContestResults(task, contest.contestKey());
                Map<String, ContestStudentResult> byRegNo = indexResultsByRegNo(contestResults);

                for (int r = firstDataRow; r <= lastRow; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    String regNo = excelParserService.readCell(row, header.regIdx(), formatter);
                    String name = excelParserService.readCell(row, header.nameIdx(), formatter);
                    String username = excelParserService.readCell(row, header.userIdx(), formatter);
                    if (regNo.isEmpty() && name.isEmpty() && username.isEmpty()) {
                        continue;
                    }
                    if (regNo.isEmpty() && excelParserService.isSummaryFooterRow(username)) {
                        break;
                    }
                    if (regNo.isEmpty()) {
                        continue;
                    }
                    ContestStudentResult result = byRegNo.get(excelParserService.normalizeKey(regNo));
                    writeContestRowCells(row, startCol, result, yesStyle, noStyle, plainDataStyle, incompleteStyle, errorStyle);
                }

                sheet.setColumnWidth(startCol, RESULT_COL_WIDTH);
                sheet.setColumnWidth(startCol + 1, RESULT_COL_WIDTH);
            }
        } else {
            int startCol = findFirstEmptyColumns(sheet, 1, formatter);
            writeDateRangeHeader(workbook, sheet, header.rowIndex(), startCol, task, headerFontSpec);
            Map<String, ContestStudentResult> byRegNo = indexResultsByRegNo(task.results());

            for (int r = firstDataRow; r <= lastRow; r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                String regNo = excelParserService.readCell(row, header.regIdx(), formatter);
                String name = excelParserService.readCell(row, header.nameIdx(), formatter);
                String username = excelParserService.readCell(row, header.userIdx(), formatter);
                if (regNo.isEmpty() && name.isEmpty() && username.isEmpty()) {
                    continue;
                }
                if (regNo.isEmpty() && excelParserService.isSummaryFooterRow(username)) {
                    break;
                }
                if (regNo.isEmpty()) {
                    continue;
                }
                ContestStudentResult result = byRegNo.get(excelParserService.normalizeKey(regNo));
                writeSolvedCell(getOrCreateCell(row, startCol), result, plainDataStyle, incompleteStyle, errorStyle);
            }
            sheet.setColumnWidth(startCol, RESULT_COL_WIDTH);
        }
    }

    private List<ContestSelection> resolveOrderedContests(String platform, FetchTaskStatus task) {
        if (task.contests() != null && !task.contests().isEmpty()) {
            List<ContestSelection> copy = new ArrayList<>(task.contests());
            copy.sort(Comparator.comparingLong(ContestSelection::startTimeSeconds)
                    .thenComparing(c -> c.contestDate() != null ? c.contestDate() : "")
                    .thenComparing(ContestSelection::displayTitle, String.CASE_INSENSITIVE_ORDER));
            return copy;
        }
        String fallbackCode = task.contestId() > 0 ? String.valueOf(task.contestId()) : "";
        String fallbackName = task.contestName() != null && !task.contestName().isBlank()
                ? task.contestName().trim()
                : "Contest";
        return List.of(new ContestSelection(
                platform, fallbackCode, fallbackName, task.contestDate() != null ? task.contestDate() : "",
                0L, 0L, "", ""
        ));
    }

    private List<ContestStudentResult> resolveContestResults(FetchTaskStatus task, String contestKey) {
        if (task.resultsByContest() != null && !task.resultsByContest().isEmpty()) {
            List<ContestStudentResult> keyed = task.resultsByContest().get(contestKey);
            if (keyed != null) {
                return keyed;
            }
            if (task.contests() != null && task.contests().size() == 1) {
                return task.resultsByContest().values().iterator().next();
            }
        }
        return task.results() != null ? task.results() : List.of();
    }

    private Map<String, ContestStudentResult> indexResultsByRegNo(List<ContestStudentResult> results) {
        Map<String, ContestStudentResult> byRegNo = new HashMap<>();
        for (ContestStudentResult res : results) {
            byRegNo.put(excelParserService.normalizeKey(res.registerNumber()), res);
        }
        return byRegNo;
    }

    /**
     * Creates a dedicated "<Platform>" sheet on first download when the workbook only has a general student sheet.
     */
    private Sheet createPlatformSheetFromGeneral(
            XSSFWorkbook workbook,
            String platform,
            ExcelParserService.PlatformSheetSource source,
            DataFormatter formatter
    ) {
        Sheet generalSheet = source.sheet();
        ExcelParserService.HeaderMatch generalHeader = source.header();
        FontSpec fontSpec = detectFontSpec(workbook, generalSheet, generalHeader.rowIndex() + 1, generalHeader.userIdx());

        Sheet created = workbook.createSheet(platform);
        CellStyle headerStyle = createHeaderCellStyle(workbook, fontSpec);
        CellStyle plainStyle = createDataCellStyle(workbook, fontSpec, false, null);

        Row headerRow = created.createRow(0);
        writeStyledString(headerRow, 0, "Register Number", headerStyle);
        writeStyledString(headerRow, 1, "Name", headerStyle);
        writeStyledString(headerRow, 2, platform + " ID", headerStyle);

        int targetRowIdx = 1;
        int firstDataRow = generalHeader.rowIndex() + 1;
        int lastRow = generalSheet.getLastRowNum();
        for (int r = firstDataRow; r <= lastRow; r++) {
            Row srcRow = generalSheet.getRow(r);
            if (srcRow == null) {
                continue;
            }
            String regNo = excelParserService.readCell(srcRow, generalHeader.regIdx(), formatter);
            String name = excelParserService.readCell(srcRow, generalHeader.nameIdx(), formatter);
            String handle = excelParserService.readCell(srcRow, generalHeader.userIdx(), formatter);

            if (regNo.isEmpty() && name.isEmpty() && handle.isEmpty()) {
                continue;
            }
            if (regNo.isEmpty() && excelParserService.isSummaryFooterRow(handle)) {
                break;
            }
            if (regNo.isEmpty()) {
                continue;
            }

            Row dstRow = created.createRow(targetRowIdx++);
            writeStyledString(dstRow, 0, regNo, plainStyle);
            writeStyledString(dstRow, 1, name, plainStyle);
            writeStyledString(dstRow, 2, handle, plainStyle);
        }

        created.setColumnWidth(0, REG_NO_COL_WIDTH);
        created.setColumnWidth(1, NAME_COL_WIDTH);
        created.setColumnWidth(2, HANDLE_COL_WIDTH);
        return created;
    }

    /**
     * Builds a styled .xlsx workbook containing Combined (if multi-platform) and per-platform ranking sheets.
     */
    public byte[] buildRankingWorkbook(RankingResult ranking) throws IOException {
        boolean isRating = RankingService.METRIC_RATING.equals(ranking.metric());

        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            FontSpec fontSpec = new FontSpec(DEFAULT_FONT_NAME, DEFAULT_FONT_SIZE);
            CellStyle headerStyle = createHeaderCellStyle(workbook, fontSpec);
            CellStyle plainStyle = createDataCellStyle(workbook, fontSpec, false, null);
            CellStyle boldStyle = createDataCellStyle(workbook, fontSpec, true, null);
            CellStyle errorStyle = createDataCellStyle(workbook, fontSpec, true, new byte[]{(byte) 254, (byte) 226, (byte) 226});

            if (ranking.platforms().size() > 1) {
                writeCombinedRankingSheet(workbook, ranking, isRating, headerStyle, plainStyle, boldStyle, errorStyle);
            }
            for (String platform : ranking.platforms()) {
                writeSinglePlatformRankingSheet(
                        workbook,
                        platform,
                        ranking.platformRows().getOrDefault(platform, List.of()),
                        isRating,
                        headerStyle,
                        plainStyle,
                        boldStyle,
                        errorStyle
                );
            }

            workbook.write(out);
            return out.toByteArray();
        }
    }

    private void writeCombinedRankingSheet(
            XSSFWorkbook workbook,
            RankingResult ranking,
            boolean isRating,
            CellStyle headerStyle,
            CellStyle plainStyle,
            CellStyle boldStyle,
            CellStyle errorStyle
    ) {
        Sheet sheet = workbook.createSheet("Combined Ranking");
        List<String> platforms = ranking.platforms();

        Row header = sheet.createRow(0);
        int col = 0;
        writeStyledHeaderWithWidth(sheet, header, col++, "Rank", headerStyle, RANK_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, "Register Number", headerStyle, REG_NO_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, "Student Name", headerStyle, NAME_COL_WIDTH);
        for (String p : platforms) {
            writeStyledHeaderWithWidth(sheet, header, col++, p + " Handle", headerStyle, HANDLE_COL_WIDTH);
            writeStyledHeaderWithWidth(sheet, header, col++, isRating ? p + " Rating" : p + " Solved", headerStyle, RESULT_COL_WIDTH);
            if (isRating) {
                writeStyledHeaderWithWidth(sheet, header, col++, p + " Scaled (/100)", headerStyle, RESULT_COL_WIDTH);
            }
        }
        writeStyledHeaderWithWidth(sheet, header, col++, isRating ? "Combined Score (/100)" : "Total Solved", headerStyle, RESULT_COL_WIDTH);

        List<RankingRow> rows = ranking.combinedRows();
        for (int r = 0; r < rows.size(); r++) {
            RankingRow item = rows.get(r);
            Row row = sheet.createRow(r + 1);
            int c = 0;
            writeStyledString(row, c++, item.rankDisplay(), item.hasError() ? errorStyle : boldStyle);
            writeStyledString(row, c++, item.registerNumber(), plainStyle);
            writeStyledString(row, c++, item.studentName(), plainStyle);

            for (String p : platforms) {
                writeStyledString(row, c++, item.handles().getOrDefault(p, ""), plainStyle);
                String rawVal = item.rawDisplayByPlatform().getOrDefault(p, "");
                boolean cellFailed = "Partial".equals(rawVal) || "Check username".equals(rawVal)
                        || "Incomplete".equals(rawVal) || "Error".equalsIgnoreCase(rawVal);
                writeRankingMetricCell(row, c++, rawVal, cellFailed ? errorStyle : plainStyle);
                if (isRating) {
                    Double scaled = item.scaledByPlatform().get(p);
                    if (scaled != null) {
                        writeStyledNumber(row, c++, scaled, plainStyle);
                    } else {
                        writeStyledString(row, c++, cellFailed ? rawVal : "Incomplete", errorStyle);
                    }
                }
            }

            if (item.hasError() || item.scoreValue() == null) {
                writeStyledString(row, c++, item.scoreDisplay(), errorStyle);
            } else if (isRating) {
                writeStyledNumber(row, c++, item.scoreValue(), boldStyle);
            } else {
                writeStyledNumber(row, c++, Math.round(item.scoreValue()), boldStyle);
            }
        }
    }

    private void writeSinglePlatformRankingSheet(
            XSSFWorkbook workbook,
            String platform,
            List<RankingRow> rows,
            boolean isRating,
            CellStyle headerStyle,
            CellStyle plainStyle,
            CellStyle boldStyle,
            CellStyle errorStyle
    ) {
        Sheet sheet = workbook.createSheet(platform + " Ranking");
        Row header = sheet.createRow(0);
        int col = 0;
        writeStyledHeaderWithWidth(sheet, header, col++, "Rank", headerStyle, RANK_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, "Register Number", headerStyle, REG_NO_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, "Student Name", headerStyle, NAME_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, platform + " Handle", headerStyle, HANDLE_COL_WIDTH);
        writeStyledHeaderWithWidth(sheet, header, col++, isRating ? "Rating" : "Problem Solved", headerStyle, RESULT_COL_WIDTH);
        if (isRating) {
            writeStyledHeaderWithWidth(sheet, header, col++, "Scaled (/100)", headerStyle, RESULT_COL_WIDTH);
        }

        for (int r = 0; r < rows.size(); r++) {
            RankingRow item = rows.get(r);
            Row row = sheet.createRow(r + 1);
            int c = 0;
            writeStyledString(row, c++, item.rankDisplay(), item.hasError() ? errorStyle : boldStyle);
            writeStyledString(row, c++, item.registerNumber(), plainStyle);
            writeStyledString(row, c++, item.studentName(), plainStyle);
            writeStyledString(row, c++, item.handles().getOrDefault(platform, ""), plainStyle);

            String rawVal = item.rawDisplayByPlatform().getOrDefault(platform, "");
            writeRankingMetricCell(row, c++, rawVal, item.hasError() ? errorStyle : boldStyle);
            if (isRating) {
                Double scaled = item.scaledByPlatform().get(platform);
                if (scaled != null) {
                    writeStyledNumber(row, c++, scaled, plainStyle);
                } else {
                    writeStyledString(row, c++, rawVal.isEmpty() ? "Incomplete" : rawVal, errorStyle);
                }
            }
        }
    }

    private void writeStyledHeaderWithWidth(
            Sheet sheet,
            Row row,
            int colIdx,
            String value,
            CellStyle style,
            int widthUnits
    ) {
        writeStyledString(row, colIdx, value, style);
        sheet.setColumnWidth(colIdx, widthUnits);
    }

    private void writeStyledString(Row row, int colIdx, String value, CellStyle style) {
        Cell cell = getOrCreateCell(row, colIdx);
        cell.setCellValue(value != null ? value : "");
        cell.setCellStyle(style);
    }

    private void writeStyledNumber(Row row, int colIdx, double value, CellStyle style) {
        Cell cell = getOrCreateCell(row, colIdx);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private void writeRankingMetricCell(Row row, int colIdx, String rawVal, CellStyle style) {
        if (rawVal != null && rawVal.matches("^-?\\d+(\\.\\d+)?$")) {
            writeStyledNumber(row, colIdx, Double.parseDouble(rawVal), style);
        } else {
            writeStyledString(row, colIdx, rawVal, style);
        }
    }

    /**
     * Backwards-compatible delegate for writing contest results.
     */
    public byte[] writeContestResults(Path inputFile, String platform, FetchTaskStatus task) throws IOException {
        return writeResults(inputFile, platform, task);
    }

    private void writeContestRowCells(
            Row row,
            int startCol,
            ContestStudentResult result,
            CellStyle yesStyle,
            CellStyle noStyle,
            CellStyle plainDataStyle,
            CellStyle incompleteStyle,
            CellStyle errorStyle
    ) {
        Cell attendedCell = getOrCreateCell(row, startCol);
        Cell solvedCell = getOrCreateCell(row, startCol + 1);

        if (result == null) {
            attendedCell.setCellValue("Error");
            attendedCell.setCellStyle(errorStyle);
            solvedCell.setCellValue("Error");
            solvedCell.setCellStyle(errorStyle);
            return;
        }

        if (ExcelResultStyles.isSuccessNo(result.attended())) {
            attendedCell.setCellValue("No");
            attendedCell.setCellStyle(noStyle);
            solvedCell.setCellValue("NA");
            solvedCell.setCellStyle(plainDataStyle);
        } else if (ExcelResultStyles.isSuccessYes(result.attended())) {
            Integer solvedInt = tryParseInt(result.problemsSolved());
            if (solvedInt != null) {
                attendedCell.setCellValue("Yes");
                attendedCell.setCellStyle(yesStyle);
                solvedCell.setCellValue(solvedInt);
                solvedCell.setCellStyle(plainDataStyle);
            } else {
                attendedCell.setCellValue("Error");
                attendedCell.setCellStyle(errorStyle);
                solvedCell.setCellValue("Error");
                solvedCell.setCellStyle(errorStyle);
            }
        } else {
            attendedCell.setCellValue("Error");
            attendedCell.setCellStyle(errorStyle);
            solvedCell.setCellValue("Error");
            solvedCell.setCellStyle(errorStyle);
        }
    }

    private void writeSolvedCell(
            Cell cell,
            ContestStudentResult result,
            CellStyle plainDataStyle,
            CellStyle incompleteStyle,
            CellStyle errorStyle
    ) {
        if (result == null) {
            cell.setCellValue("Error");
            cell.setCellStyle(errorStyle);
            return;
        }

        Integer solvedInt = tryParseInt(result.problemsSolved());
        if (solvedInt != null) {
            cell.setCellValue(solvedInt);
            cell.setCellStyle(plainDataStyle);
        } else {
            cell.setCellValue("Error");
            cell.setCellStyle(errorStyle);
        }
    }

    /**
     * Scans from column 0 left-to-right to find the first block of 'count' completely empty columns.
     */
    private int findFirstEmptyColumns(Sheet sheet, int count, DataFormatter formatter) {
        int col = 0;
        while (true) {
            boolean allEmpty = true;
            for (int offset = 0; offset < count; offset++) {
                if (!isColumnEmpty(sheet, col + offset, formatter)) {
                    allEmpty = false;
                    col = col + offset + 1;
                    break;
                }
            }
            if (allEmpty) {
                return col;
            }
        }
    }

    private boolean isColumnEmpty(Sheet sheet, int colIdx, DataFormatter formatter) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (colIdx >= region.getFirstColumn() && colIdx <= region.getLastColumn()) {
                return false;
            }
        }

        int firstRow = sheet.getFirstRowNum();
        int lastRow = sheet.getLastRowNum();
        for (int r = firstRow; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            Cell cell = row.getCell(colIdx);
            if (cell == null || cell.getCellType() == CellType.BLANK) {
                continue;
            }
            if (cell.getCellType() == CellType.FORMULA) {
                return false;
            }
            if (!excelParserService.readCell(row, colIdx, formatter).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private int findExistingContestColumn(
            Sheet sheet,
            int headerRowIdx,
            ContestHeaderSpec spec,
            DataFormatter formatter
    ) {
        int rowIdx = headerRowIdx >= 1 ? headerRowIdx - 1 : 0;
        Row row = sheet.getRow(rowIdx);
        if (row == null || row.getLastCellNum() < 0) {
            return -1;
        }
        String normShort = normalizeHeader(spec.attended());
        String normFull = normalizeHeader(spec.fullAttended());
        String normTopShort = normalizeHeader(spec.topLabel());
        String normTopFull = normalizeHeader(spec.fullTopLabel());
        String normLegacyDot = normalizeHeader(spec.legacyDotTopLabel());

        for (int c = 0; c < row.getLastCellNum(); c++) {
            String cellText = normalizeHeader(readHeaderCellWithMergedFallback(sheet, rowIdx, c, formatter));
            if (cellText.isEmpty()) {
                continue;
            }
            if (headerRowIdx >= 1) {
                if (cellText.equals(normTopShort)
                        || cellText.equals(normTopFull)
                        || (!normLegacyDot.isEmpty() && cellText.equals(normLegacyDot))) {
                    return c;
                }
            } else if (cellText.equals(normShort) || cellText.equals(normFull)) {
                return c;
            }
        }
        return -1;
    }

    private String readHeaderCellWithMergedFallback(Sheet sheet, int rowIdx, int colIdx, DataFormatter formatter) {
        try {
            Row row = sheet.getRow(rowIdx);
            if (row != null) {
                String direct = excelParserService.readCell(row, colIdx, formatter);
                if (direct != null && !direct.isEmpty()) {
                    return direct;
                }
            }
            for (CellRangeAddress region : sheet.getMergedRegions()) {
                if (region.isInRange(rowIdx, colIdx)) {
                    Row firstRow = sheet.getRow(region.getFirstRow());
                    if (firstRow != null) {
                        return excelParserService.readCell(firstRow, region.getFirstColumn(), formatter);
                    }
                }
            }
        } catch (Exception ignored) {
            return "";
        }
        return "";
    }

    private String normalizeHeader(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replace('\u2026', ' ')
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private ContestHeaderSpec formatContestHeaders(String contestDate, String contestName) {
        String rawDate = contestDate != null ? contestDate.trim() : "";
        String ddMmYyyy = formatDdMmYyyy(rawDate);
        String dotDate = formatDotDate(rawDate);
        String baseName = contestName != null && !contestName.isBlank() ? contestName.trim() : "Contest";

        String prefix = ddMmYyyy.isEmpty() ? "" : ddMmYyyy + " ";
        String fullLabel = prefix + baseName;
        String fullAttended = fullLabel + " - Attended";
        String fullSolved = fullLabel + " - Solved";

        int maxNameLen = Math.max(8, MAX_HEADER_LENGTH - prefix.length() - " - Attended".length());
        boolean truncated = baseName.length() > maxNameLen;
        String shortName = truncated
                ? baseName.substring(0, Math.max(1, maxNameLen - 1)).trim() + "…"
                : baseName;

        String shortLabel = prefix + shortName;
        String attended = shortLabel + " - Attended";
        String solved = shortLabel + " - Solved";

        String topLabel = ddMmYyyy.isEmpty() ? shortName : "DATE: " + ddMmYyyy + "\n" + shortName;
        String fullTopLabel = ddMmYyyy.isEmpty() ? baseName : "DATE: " + ddMmYyyy + "\n" + baseName;
        String legacyDotTopLabel = dotDate.isEmpty() ? "" : "DATE: " + dotDate + "\n" + baseName;
        return new ContestHeaderSpec(
                fullLabel, attended, solved, fullAttended, fullSolved,
                topLabel, fullTopLabel, legacyDotTopLabel, truncated, baseName
        );
    }

    private void writeContestHeaders(
            XSSFWorkbook workbook,
            Sheet sheet,
            int headerRowIdx,
            int startCol,
            ContestHeaderSpec spec,
            CellStyle headerStyle,
            Drawing<?> drawing,
            CreationHelper creationHelper
    ) {
        if (headerRowIdx >= 1) {
            Row topRow = getOrCreateRow(sheet, headerRowIdx - 1);
            Cell mergedLeft = getOrCreateCell(topRow, startCol);
            Cell mergedRight = getOrCreateCell(topRow, startCol + 1);
            mergedLeft.setCellValue(spec.topLabel());
            mergedLeft.setCellStyle(headerStyle);
            mergedRight.setCellStyle(headerStyle);
            ensureMergedRegion(sheet, headerRowIdx - 1, startCol, startCol + 1);
            if (spec.truncated() && drawing != null) {
                attachCellComment(mergedLeft, spec.fullTopLabel(), drawing, creationHelper);
            }

            Row subHeaderRow = getOrCreateRow(sheet, headerRowIdx);
            Cell c1 = getOrCreateCell(subHeaderRow, startCol);
            c1.setCellValue("ATTENDED\nYES / NO");
            c1.setCellStyle(headerStyle);

            Cell c2 = getOrCreateCell(subHeaderRow, startCol + 1);
            c2.setCellValue("NO OF\nPROBLEMS\nSOLVED");
            c2.setCellStyle(headerStyle);
        } else {
            Row headerRow = getOrCreateRow(sheet, 0);
            Cell c1 = getOrCreateCell(headerRow, startCol);
            c1.setCellValue(spec.attended());
            c1.setCellStyle(headerStyle);
            if (spec.truncated() && drawing != null) {
                attachCellComment(c1, spec.fullAttended(), drawing, creationHelper);
            }

            Cell c2 = getOrCreateCell(headerRow, startCol + 1);
            c2.setCellValue(spec.solved());
            c2.setCellStyle(headerStyle);
            if (spec.truncated() && drawing != null) {
                attachCellComment(c2, spec.fullSolved(), drawing, creationHelper);
            }
        }
    }

    private void attachCellComment(
            Cell cell,
            String fullText,
            Drawing<?> drawing,
            CreationHelper creationHelper
    ) {
        if (cell.getCellComment() != null) {
            cell.removeCellComment();
        }
        ClientAnchor anchor = creationHelper.createClientAnchor();
        anchor.setCol1(cell.getColumnIndex());
        anchor.setCol2(cell.getColumnIndex() + 4);
        anchor.setRow1(cell.getRowIndex());
        anchor.setRow2(cell.getRowIndex() + 3);
        Comment comment = drawing.createCellComment(anchor);
        comment.setString(creationHelper.createRichTextString(fullText));
        cell.setCellComment(comment);
    }

    private void ensureMergedRegion(Sheet sheet, int rowIdx, int firstCol, int lastCol) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.getFirstRow() == rowIdx && region.getLastRow() == rowIdx
                    && region.getFirstColumn() == firstCol && region.getLastColumn() == lastCol) {
                return;
            }
        }
        sheet.addMergedRegion(new CellRangeAddress(rowIdx, rowIdx, firstCol, lastCol));
    }

    private void writeDateRangeHeader(
            XSSFWorkbook workbook,
            Sheet sheet,
            int headerRowIdx,
            int startCol,
            FetchTaskStatus task,
            FontSpec fontSpec
    ) {
        CellStyle headerStyle = createHeaderCellStyle(workbook, fontSpec);
        String startIso = task.contestDate() != null ? task.contestDate().trim() : "";
        String endIso = task.endDate() != null ? task.endDate().trim() : "";
        boolean isRange = "RANGE".equalsIgnoreCase(task.featureType()) && !endIso.isEmpty() && !endIso.equals(startIso);

        if (headerRowIdx >= 1) {
            Row topRow = getOrCreateRow(sheet, headerRowIdx - 1);
            Cell topCell = getOrCreateCell(topRow, startCol);
            String dotStart = formatDotDate(startIso);
            String dotEnd = formatDotDate(endIso);
            topCell.setCellValue(isRange ? "DATE: " + dotStart + " to " + dotEnd : "DATE: " + dotStart);
            topCell.setCellStyle(headerStyle);

            Row subHeaderRow = getOrCreateRow(sheet, headerRowIdx);
            Cell subCell = getOrCreateCell(subHeaderRow, startCol);
            subCell.setCellValue("NO OF\nPROBLEMS\nSOLVED");
            subCell.setCellStyle(headerStyle);
        } else {
            Row headerRow = getOrCreateRow(sheet, 0);
            Cell cell = getOrCreateCell(headerRow, startCol);
            cell.setCellValue(isRange ? startIso + " to " + endIso + " Solved" : startIso + " Solved");
            cell.setCellStyle(headerStyle);
        }
    }

    private FontSpec detectFontSpec(XSSFWorkbook workbook, Sheet sheet, int rowIdx, int colIdx) {
        Row row = sheet.getRow(rowIdx);
        if (row != null && colIdx >= 0) {
            Cell sample = row.getCell(colIdx);
            if (sample != null && sample.getCellStyle() != null) {
                Font existing = workbook.getFontAt(sample.getCellStyle().getFontIndex());
                if (existing != null && existing.getFontName() != null && existing.getFontHeightInPoints() > 0) {
                    return new FontSpec(existing.getFontName(), existing.getFontHeightInPoints());
                }
            }
        }
        return new FontSpec(DEFAULT_FONT_NAME, DEFAULT_FONT_SIZE);
    }

    private String formatDotDate(String isoDate) {
        if (isoDate.isEmpty()) {
            return "";
        }
        try {
            return LocalDate.parse(isoDate).format(DOT_DATE_FORMAT);
        } catch (DateTimeParseException ex) {
            return isoDate;
        }
    }

    private String formatDdMmYyyy(String isoDate) {
        if (isoDate == null || isoDate.isBlank()) {
            return "";
        }
        String trimmed = isoDate.trim();
        try {
            return LocalDate.parse(trimmed).format(DD_MM_YYYY_FORMAT);
        } catch (DateTimeParseException ex) {
            return trimmed;
        }
    }

    private Row getOrCreateRow(Sheet sheet, int rowIdx) {
        Row row = sheet.getRow(rowIdx);
        return row != null ? row : sheet.createRow(rowIdx);
    }

    private Cell getOrCreateCell(Row row, int colIdx) {
        Cell cell = row.getCell(colIdx);
        return cell != null ? cell : row.createCell(colIdx);
    }

    private CellStyle createHeaderCellStyle(XSSFWorkbook workbook, FontSpec fontSpec) {
        XSSFCellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setFontName(fontSpec.name());
        font.setFontHeightInPoints(fontSpec.size());
        font.setBold(true);
        style.setFont(font);
        style.setWrapText(true);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        applyThinBorders(style);
        return style;
    }

    private CellStyle createErrorCellStyle(XSSFWorkbook workbook, FontSpec fontSpec) {
        XSSFCellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setFontName(fontSpec.name());
        font.setFontHeightInPoints(fontSpec.size());
        font.setBold(true);
        if (font instanceof org.apache.poi.xssf.usermodel.XSSFFont xFont) {
            xFont.setColor(new XSSFColor(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, new DefaultIndexedColorMap()));
        }
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0xC0, 0x00, 0x00}, new DefaultIndexedColorMap()));
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        applyThinBorders(style);
        return style;
    }

    private CellStyle createDataCellStyle(XSSFWorkbook workbook, FontSpec fontSpec, boolean bold, byte[] rgbFill) {
        XSSFCellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setFontName(fontSpec.name());
        font.setFontHeightInPoints(fontSpec.size());
        font.setBold(bold);
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        if (rgbFill != null) {
            style.setFillForegroundColor(new XSSFColor(rgbFill, new DefaultIndexedColorMap()));
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        applyThinBorders(style);
        return style;
    }

    private void applyThinBorders(CellStyle style) {
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    private Integer tryParseInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private record ContestHeaderSpec(
            String fullLabel,
            String attended,
            String solved,
            String fullAttended,
            String fullSolved,
            String topLabel,
            String fullTopLabel,
            String legacyDotTopLabel,
            boolean truncated,
            String fullContestName
    ) {
    }

    private record FontSpec(String name, short size) {
    }
}
