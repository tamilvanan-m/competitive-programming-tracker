package com.cptracker.service;

import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import com.cptracker.model.RankingResult;
import com.cptracker.model.RankingRow;
import com.cptracker.service.RankingService;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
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
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Appends fetched results into the first empty columns from left to right without overwriting existing data.
 */
@Service
public class ExcelWriterService {

    private static final String DEFAULT_FONT_NAME = "Bookman Old Style";
    private static final short DEFAULT_FONT_SIZE = 11;
    private static final DateTimeFormatter DOT_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final ExcelParserService excelParserService;

    public ExcelWriterService(ExcelParserService excelParserService) {
        this.excelParserService = excelParserService;
    }

    /**
     * Writes Contest (2 columns) or Date/Date Range (1 column) results into the first empty column(s).
     */
    public byte[] writeResults(Path inputFile, String platform, FetchTaskStatus task) throws IOException {
        boolean isContest = "CONTEST".equalsIgnoreCase(task.featureType());
        int colsNeeded = isContest ? 2 : 1;

        try (InputStream is = Files.newInputStream(inputFile);
             XSSFWorkbook workbook = new XSSFWorkbook(is);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            DataFormatter formatter = new DataFormatter();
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

            FontSpec dataFontSpec = detectFontSpec(workbook, sheet, header.rowIndex() + 1, header.userIdx());
            FontSpec headerFontSpec = detectFontSpec(workbook, sheet, header.rowIndex(), header.userIdx());

            int startCol = findFirstEmptyColumns(sheet, colsNeeded, formatter);

            if (isContest) {
                writeContestHeaders(
                        workbook, sheet, header.rowIndex(), startCol,
                        task.contestDate(), task.contestName(), headerFontSpec
                );
            } else {
                writeDateRangeHeader(workbook, sheet, header.rowIndex(), startCol, task, headerFontSpec);
            }

            Map<String, ContestStudentResult> byRegNo = new HashMap<>();
            for (ContestStudentResult res : task.results()) {
                byRegNo.put(excelParserService.normalizeKey(res.registerNumber()), res);
            }

            CellStyle yesStyle = createDataCellStyle(workbook, dataFontSpec, false, new byte[]{(byte) 183, (byte) 225, (byte) 205});
            CellStyle noStyle = createDataCellStyle(workbook, dataFontSpec, false, new byte[]{(byte) 244, (byte) 204, (byte) 204});
            CellStyle plainDataStyle = createDataCellStyle(workbook, dataFontSpec, false, null);
            CellStyle incompleteStyle = createDataCellStyle(workbook, dataFontSpec, true, new byte[]{(byte) 254, (byte) 243, (byte) 199});
            CellStyle errorStyle = createDataCellStyle(workbook, dataFontSpec, true, new byte[]{(byte) 254, (byte) 226, (byte) 226});

            int firstDataRow = header.rowIndex() + 1;
            int lastRow = sheet.getLastRowNum();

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
                if (isContest) {
                    writeContestRowCells(row, startCol, result, yesStyle, noStyle, plainDataStyle, incompleteStyle, errorStyle);
                } else {
                    writeSolvedCell(getOrCreateCell(row, startCol), result, plainDataStyle, incompleteStyle, errorStyle);
                }
            }

            sheet.setColumnWidth(startCol, (isContest ? 18 : 24) * 256);
            if (isContest) {
                sheet.setColumnWidth(startCol + 1, 18 * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        }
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

        created.setColumnWidth(0, 18 * 256);
        created.setColumnWidth(1, 26 * 256);
        created.setColumnWidth(2, 22 * 256);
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
        writeStyledString(header, col++, "Rank", headerStyle);
        writeStyledString(header, col++, "Register Number", headerStyle);
        writeStyledString(header, col++, "Student Name", headerStyle);
        for (String p : platforms) {
            writeStyledString(header, col++, p + " Handle", headerStyle);
            writeStyledString(header, col++, isRating ? p + " Rating" : p + " Solved", headerStyle);
            if (isRating) {
                writeStyledString(header, col++, p + " Scaled (/100)", headerStyle);
            }
        }
        writeStyledString(header, col++, isRating ? "Combined Score (/100)" : "Total Solved", headerStyle);
        writeStyledString(header, col++, "Notes", headerStyle);

        int totalCols = col;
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
            writeStyledString(row, c++, item.notes(), plainStyle);
        }

        autoSizeRankingSheet(sheet, totalCols);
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
        writeStyledString(header, col++, "Rank", headerStyle);
        writeStyledString(header, col++, "Register Number", headerStyle);
        writeStyledString(header, col++, "Student Name", headerStyle);
        writeStyledString(header, col++, platform + " Handle", headerStyle);
        writeStyledString(header, col++, isRating ? "Rating" : "Problems Solved", headerStyle);
        if (isRating) {
            writeStyledString(header, col++, "Scaled (/100)", headerStyle);
        }
        writeStyledString(header, col++, "Notes", headerStyle);

        int totalCols = col;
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
            writeStyledString(row, c++, item.notes(), plainStyle);
        }

        autoSizeRankingSheet(sheet, totalCols);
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

    private void autoSizeRankingSheet(Sheet sheet, int columnCount) {
        for (int c = 0; c < columnCount; c++) {
            sheet.autoSizeColumn(c);
            int padded = Math.min(12_000, sheet.getColumnWidth(c) + 700);
            sheet.setColumnWidth(c, padded);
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

        attendedCell.setCellValue(result.attended());
        if ("Yes".equalsIgnoreCase(result.attended())) {
            attendedCell.setCellStyle(yesStyle);
        } else if ("No".equalsIgnoreCase(result.attended())) {
            attendedCell.setCellStyle(noStyle);
        } else if ("Incomplete".equalsIgnoreCase(result.attended())) {
            attendedCell.setCellStyle(incompleteStyle);
        } else {
            attendedCell.setCellStyle(errorStyle);
        }

        writeSolvedCell(solvedCell, result, plainDataStyle, incompleteStyle, errorStyle);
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
        } else if ("NA".equalsIgnoreCase(result.problemsSolved())) {
            cell.setCellValue("NA");
            cell.setCellStyle(plainDataStyle);
        } else if ("Incomplete".equalsIgnoreCase(result.problemsSolved())) {
            cell.setCellValue("Incomplete");
            cell.setCellStyle(incompleteStyle);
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

    private void writeContestHeaders(
            XSSFWorkbook workbook,
            Sheet sheet,
            int headerRowIdx,
            int startCol,
            String contestDate,
            String contestName,
            FontSpec fontSpec
    ) {
        CellStyle headerStyle = createHeaderCellStyle(workbook, fontSpec);
        String datePart = contestDate != null ? contestDate.trim() : "";
        String baseName = contestName != null ? contestName.trim() : "Contest";

        if (headerRowIdx >= 1) {
            Row topRow = getOrCreateRow(sheet, headerRowIdx - 1);
            Cell mergedLeft = getOrCreateCell(topRow, startCol);
            Cell mergedRight = getOrCreateCell(topRow, startCol + 1);
            String formattedDate = formatDotDate(datePart);
            mergedLeft.setCellValue(formattedDate.isEmpty() ? baseName : "DATE: " + formattedDate + "\n" + baseName);
            mergedLeft.setCellStyle(headerStyle);
            mergedRight.setCellStyle(headerStyle);
            ensureMergedRegion(sheet, headerRowIdx - 1, startCol, startCol + 1);

            Row subHeaderRow = getOrCreateRow(sheet, headerRowIdx);
            Cell c1 = getOrCreateCell(subHeaderRow, startCol);
            c1.setCellValue("ATTENDED\nYES / NO");
            c1.setCellStyle(headerStyle);

            Cell c2 = getOrCreateCell(subHeaderRow, startCol + 1);
            c2.setCellValue("NO OF\nPROBLEMS\nSOLVED");
            c2.setCellStyle(headerStyle);
        } else {
            String label = datePart.isEmpty() ? baseName : datePart + " " + baseName;
            Row headerRow = getOrCreateRow(sheet, 0);
            Cell c1 = getOrCreateCell(headerRow, startCol);
            c1.setCellValue(label + " - Attended");
            c1.setCellStyle(headerStyle);

            Cell c2 = getOrCreateCell(headerRow, startCol + 1);
            c2.setCellValue(label + " - Solved");
            c2.setCellStyle(headerStyle);
        }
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

    private record FontSpec(String name, short size) {
    }
}
