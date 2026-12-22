package com.cptracker.service;

import com.cptracker.config.TrackerProperties;
import com.cptracker.model.ParseResult;
import com.cptracker.model.UnifiedStudent;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Validates .xlsx files, enforces row/column rules, and matches students across sheets by Register Number.
 */
@Service
public class ExcelParserService {

    public static final List<String> SUPPORTED_PLATFORMS = List.of("Codeforces", "LeetCode", "CodeChef");
    public static final List<String> REQUIRED_COLUMNS = List.of("Register Number", "Name", "Username");

    private static final int MAX_HEADER_SCAN_ROWS = 10;
    private static final List<String> REG_NUMBER_ALIASES = List.of(
            "register number", "reg number", "reg no", "register no",
            "registration number", "reg. no", "reg. number"
    );
    private static final List<String> NAME_ALIASES = List.of("name", "student name");
    private static final List<String> GENERIC_USERNAME_ALIASES = List.of(
            "username", "user name", "handle", "user id"
    );
    private static final Set<String> SUMMARY_MARKERS = Set.of("ATTENDED", "NOT ATTENDED", "TOTAL");

    private final TrackerProperties properties;

    public ExcelParserService(TrackerProperties properties) {
        this.properties = properties;
    }

    /**
     * Validates and parses the selected sheets from an uploaded .xlsx file.
     */
    public ParseResult parse(String jobId, String originalFilename, Path filePath, List<String> selectedPlatforms) {
        if (selectedPlatforms == null || selectedPlatforms.isEmpty()) {
            throw new ExcelValidationException("Please select at least one platform.");
        }

        validateXlsxFile(originalFilename, filePath);

        try (OPCPackage pkg = OPCPackage.open(filePath.toFile(), PackageAccess.READ);
             XSSFWorkbook workbook = new XSSFWorkbook(pkg)) {

            DataFormatter formatter = new DataFormatter();
            Map<String, PlatformSheetSource> matchedSources = resolveSelectedSources(workbook, selectedPlatforms, formatter);

            Map<String, UnifiedStudent> studentsByKey = new LinkedHashMap<>();
            Map<String, Integer> sheetCounts = new LinkedHashMap<>();
            List<String> warnings = new ArrayList<>();
            int totalRows = 0;

            for (String platform : selectedPlatforms) {
                PlatformSheetSource source = matchedSources.get(platform);
                List<SheetRow> rows = parseSingleSheet(source, platform, formatter, warnings);

                totalRows += rows.size();
                if (totalRows > properties.getMaxTotalRows()) {
                    throw new ExcelValidationException(
                            "Total student rows across selected sheets exceeds " + properties.getMaxTotalRows() + "."
                    );
                }

                sheetCounts.put(platform, rows.size());

                for (SheetRow row : rows) {
                    String regKey = normalizeKey(row.registerNumber());
                    UnifiedStudent student = studentsByKey.computeIfAbsent(
                            regKey,
                            ignored -> new UnifiedStudent(
                                    row.registerNumber(),
                                    row.name().isEmpty() ? "(Missing Name)" : row.name()
                            )
                    );

                    student.getUsernames().put(platform, row.username());
                    if (!row.name().isEmpty()) {
                        student.getNamesByPlatform().put(platform, row.name());
                        if ("(Missing Name)".equals(student.getDisplayName())) {
                            student.setDisplayName(row.name());
                        }
                    }
                }
            }

            List<UnifiedStudent> students = new ArrayList<>(studentsByKey.values());
            checkCrossSheetConsistency(students, selectedPlatforms, warnings);

            return new ParseResult(jobId, originalFilename, selectedPlatforms, students, sheetCounts, warnings);
        } catch (ExcelValidationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExcelValidationException(
                    "Could not read the uploaded .xlsx workbook. Please verify it is a valid Excel (.xlsx) file."
            );
        }
    }

    private void validateXlsxFile(String originalFilename, Path filePath) {
        if (originalFilename == null || !originalFilename.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new ExcelValidationException("Only .xlsx Excel files are allowed.");
        }

        try {
            long size = Files.size(filePath);
            if (size == 0) {
                throw new ExcelValidationException("Uploaded file is empty.");
            }
            if (size > properties.getMaxFileSizeBytes()) {
                long maxMb = properties.getMaxFileSizeBytes() / (1024L * 1024L);
                throw new ExcelValidationException("File exceeds the " + maxMb + " MB size limit.");
            }
        } catch (IOException ex) {
            throw new ExcelValidationException("Unable to inspect uploaded file size.");
        }

        boolean hasWorkbookXml = false;
        boolean hasMacros = false;
        try (ZipFile zip = new ZipFile(filePath.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if ("xl/workbook.xml".equals(name)) {
                    hasWorkbookXml = true;
                } else if ("xl/vbaProject.bin".equals(name)) {
                    hasMacros = true;
                }
            }
        } catch (IOException ex) {
            throw new ExcelValidationException(
                    "Invalid .xlsx file. Please upload a real Excel (.xlsx) workbook, not .xls or .csv."
            );
        }

        if (!hasWorkbookXml) {
            throw new ExcelValidationException("Uploaded file is not a valid Excel (.xlsx) workbook.");
        }
        if (hasMacros) {
            throw new ExcelValidationException("Macro-enabled workbooks are not allowed. Please save as standard .xlsx.");
        }
    }

    public Map<String, Sheet> resolveSelectedSheets(XSSFWorkbook workbook, List<String> selectedPlatforms) {
        DataFormatter formatter = new DataFormatter();
        Map<String, PlatformSheetSource> sources = resolveSelectedSources(workbook, selectedPlatforms, formatter);
        Map<String, Sheet> matched = new LinkedHashMap<>();
        sources.forEach((platform, source) -> matched.put(platform, source.sheet()));
        return matched;
    }

    /**
     * Resolves each selected platform either from its dedicated sheet or from a general multi-platform sheet.
     */
    public Map<String, PlatformSheetSource> resolveSelectedSources(
            XSSFWorkbook workbook,
            List<String> selectedPlatforms,
            DataFormatter formatter
    ) {
        Map<String, PlatformSheetSource> resolved = new LinkedHashMap<>();
        for (String platform : selectedPlatforms) {
            resolved.put(platform, resolvePlatformSource(workbook, platform, formatter));
        }
        return resolved;
    }

    /**
     * Finds the source sheet and header mapping for one platform: prefers a dedicated sheet,
     * falling back to a single general sheet containing "<Platform> ID" / "<Platform> Username" / "<Platform> Handle".
     */
    public PlatformSheetSource resolvePlatformSource(
            XSSFWorkbook workbook,
            String platform,
            DataFormatter formatter
    ) {
        List<String> availableNames = new ArrayList<>();
        Map<String, Sheet> byLowerName = new HashMap<>();

        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            Sheet sheet = workbook.getSheetAt(i);
            String name = sheet.getSheetName();
            availableNames.add(name);
            byLowerName.putIfAbsent(normalizeText(name).toLowerCase(Locale.ROOT), sheet);
        }

        Sheet dedicated = byLowerName.get(platform.toLowerCase(Locale.ROOT));
        if (dedicated != null) {
            HeaderMatch headerMatch = findHeaderRow(dedicated, platform, formatter);
            return new PlatformSheetSource(dedicated, headerMatch, false);
        }

        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            Sheet candidate = workbook.getSheetAt(i);
            String lowerSheetName = normalizeText(candidate.getSheetName()).toLowerCase(Locale.ROOT);
            boolean isOtherPlatformSheet = SUPPORTED_PLATFORMS.stream()
                    .anyMatch(p -> !p.equalsIgnoreCase(platform) && p.toLowerCase(Locale.ROOT).equals(lowerSheetName));
            if (isOtherPlatformSheet || candidate.getPhysicalNumberOfRows() == 0) {
                continue;
            }

            HeaderScan scan = scanHeaders(candidate, platform, formatter, false);
            if (scan.exactMatch() != null) {
                return new PlatformSheetSource(candidate, scan.exactMatch(), true);
            }
        }

        String foundText = availableNames.isEmpty() ? "(none)" : String.join(", ", availableNames);
        throw new ExcelValidationException(
                "Missing sheet for \"" + platform + "\". Add a \"" + platform
                        + "\" sheet, or include \"" + platform + " ID\" in a general student sheet. Sheets found in file: "
                        + foundText + "."
        );
    }

    private List<SheetRow> parseSingleSheet(
            PlatformSheetSource source,
            String platform,
            DataFormatter formatter,
            List<String> warnings
    ) {
        Sheet sheet = source.sheet();
        String sheetName = sheet.getSheetName();
        HeaderMatch headerMatch = source.header();
        int regIdx = headerMatch.regIdx();
        int nameIdx = headerMatch.nameIdx();
        int userIdx = headerMatch.userIdx();

        List<SheetRow> rows = new ArrayList<>();
        Set<String> seenRegKeys = new HashSet<>();

        int firstDataRow = headerMatch.rowIndex() + 1;
        int lastRow = sheet.getLastRowNum();

        for (int r = firstDataRow; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }

            String regNo = readCell(row, regIdx, formatter);
            String name = readCell(row, nameIdx, formatter);
            String username = readCell(row, userIdx, formatter);

            if (regNo.isEmpty() && name.isEmpty() && username.isEmpty()) {
                continue;
            }

            // Real college sheets often place ATTENDED / NOT ATTENDED / TOTAL summary blocks below students.
            if (regNo.isEmpty() && isSummaryFooterRow(username)) {
                break;
            }

            if (rows.size() >= properties.getMaxRowsPerSheet()) {
                throw new ExcelValidationException(
                        "Sheet \"" + sheetName + "\" exceeds the maximum of "
                                + properties.getMaxRowsPerSheet() + " students."
                );
            }

            int excelRowNum = r + 1;
            if (regNo.isEmpty()) {
                throw new ExcelValidationException(
                        "Row " + excelRowNum + " in sheet \"" + sheetName + "\" is missing Register Number."
                );
            }

            String regKey = normalizeKey(regNo);
            if (!seenRegKeys.add(regKey)) {
                throw new ExcelValidationException(
                        "Duplicate Register Number \"" + regNo + "\" found in sheet \"" + sheetName
                                + "\" (row " + excelRowNum + ")."
                );
            }

            if (name.isEmpty()) {
                warnings.add("Row " + excelRowNum + " in sheet \"" + sheetName + "\" (" + regNo + ") has a blank Name.");
            }
            if (username.isEmpty()) {
                warnings.add("Student \"" + regNo + "\" in sheet \"" + sheetName
                        + "\" has no Username; platform checks will output \"Error\".");
            }

            rows.add(new SheetRow(regNo, name, username));
        }

        if (rows.isEmpty()) {
            throw new ExcelValidationException("Sheet \"" + sheetName + "\" contains no student rows.");
        }

        return rows;
    }

    /**
     * Scans the top rows of a sheet because Row 1 may hold contest titles while Row 2 holds column headers.
     */
    public HeaderMatch findHeaderRow(Sheet sheet, String platform, DataFormatter formatter) {
        if (sheet.getPhysicalNumberOfRows() == 0) {
            throw new ExcelValidationException("Sheet \"" + sheet.getSheetName() + "\" is empty (missing header row).");
        }

        HeaderScan scan = scanHeaders(sheet, platform, formatter, true);
        if (scan.exactMatch() != null) {
            return scan.exactMatch();
        }

        HeaderMatch bestPartial = scan.bestPartial();
        List<String> missing = new ArrayList<>();
        if (bestPartial == null || bestPartial.regIdx() < 0) {
            missing.add("Register Number");
        }
        if (bestPartial == null || bestPartial.nameIdx() < 0) {
            missing.add("Name");
        }
        if (bestPartial == null || bestPartial.userIdx() < 0) {
            missing.add("Username (or " + platform + " ID)");
        }

        String foundText = (bestPartial == null || bestPartial.foundDisplay().isEmpty())
                ? "(none)"
                : String.join(", ", bestPartial.foundDisplay());

        throw new ExcelValidationException(
                "Sheet \"" + sheet.getSheetName() + "\" is missing required column(s): " + String.join(", ", missing)
                        + ". Found columns: " + foundText
                        + ". Expected: Register Number / REG NUMBER, Name, Username / " + platform + " ID."
        );
    }

    private HeaderScan scanHeaders(
            Sheet sheet,
            String platform,
            DataFormatter formatter,
            boolean includeGenericUsername
    ) {
        int startRow = sheet.getFirstRowNum();
        int endRow = Math.min(sheet.getLastRowNum(), startRow + MAX_HEADER_SCAN_ROWS - 1);

        List<String> usernameAliases = buildUsernameAliases(platform, includeGenericUsername);
        HeaderMatch bestPartial = null;
        int bestMatches = -1;

        for (int r = startRow; r <= endRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }

            Map<String, Integer> foundHeaders = new HashMap<>();
            List<String> foundDisplay = new ArrayList<>();
            short lastCell = row.getLastCellNum();

            for (int c = 0; c < lastCell; c++) {
                String text = readCell(row, c, formatter);
                if (!text.isEmpty()) {
                    foundDisplay.add(text);
                    foundHeaders.putIfAbsent(text.toLowerCase(Locale.ROOT), c);
                }
            }

            if (foundHeaders.isEmpty()) {
                continue;
            }

            Integer regIdx = findColumnIndex(foundHeaders, REG_NUMBER_ALIASES);
            Integer nameIdx = findColumnIndex(foundHeaders, NAME_ALIASES);
            Integer userIdx = findColumnIndex(foundHeaders, usernameAliases);

            if (regIdx != null && nameIdx != null && userIdx != null) {
                return new HeaderScan(new HeaderMatch(r, regIdx, nameIdx, userIdx, foundDisplay), null);
            }

            int matchCount = (regIdx != null ? 1 : 0) + (nameIdx != null ? 1 : 0) + (userIdx != null ? 1 : 0);
            if (matchCount > bestMatches) {
                bestMatches = matchCount;
                bestPartial = new HeaderMatch(
                        r,
                        regIdx != null ? regIdx : -1,
                        nameIdx != null ? nameIdx : -1,
                        userIdx != null ? userIdx : -1,
                        foundDisplay
                );
            }
        }
        return new HeaderScan(null, bestPartial);
    }

    private List<String> buildUsernameAliases(String platform, boolean includeGenericUsername) {
        String lowerPlatform = platform.toLowerCase(Locale.ROOT);
        List<String> aliases = new ArrayList<>();
        aliases.add(lowerPlatform + " id");
        aliases.add(lowerPlatform + " username");
        aliases.add(lowerPlatform + " handle");
        if (includeGenericUsername) {
            aliases.addAll(GENERIC_USERNAME_ALIASES);
        }
        return aliases;
    }

    private Integer findColumnIndex(Map<String, Integer> foundHeaders, List<String> aliases) {
        for (String alias : aliases) {
            Integer idx = foundHeaders.get(alias);
            if (idx != null) {
                return idx;
            }
        }
        return null;
    }

    public boolean isSummaryFooterRow(String usernameCell) {
        String upper = usernameCell.trim().toUpperCase(Locale.ROOT);
        return SUMMARY_MARKERS.contains(upper) || upper.contains("PROBLEM SOLVED");
    }

    private void checkCrossSheetConsistency(
            List<UnifiedStudent> students,
            List<String> selectedPlatforms,
            List<String> warnings
    ) {
        if (selectedPlatforms.size() == 1) {
            String platform = selectedPlatforms.get(0);
            for (UnifiedStudent student : students) {
                if (student.getUsernames().getOrDefault(platform, "").isEmpty()) {
                    student.getIssues().add("No " + platform + " username");
                }
            }
            return;
        }

        for (UnifiedStudent student : students) {
            Map<String, String> distinctLowerNames = new LinkedHashMap<>();
            for (String name : student.getNamesByPlatform().values()) {
                if (!name.isEmpty()) {
                    distinctLowerNames.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
                }
            }

            if (distinctLowerNames.size() > 1) {
                List<String> parts = new ArrayList<>();
                student.getNamesByPlatform().forEach((plat, nm) -> parts.add(plat + ": \"" + nm + "\""));
                warnings.add("Name mismatch for Register Number \"" + student.getRegisterNumber()
                        + "\" (" + String.join(", ", parts) + ").");
                student.getIssues().add("Name mismatch");
            }

            for (String platform : selectedPlatforms) {
                if (!student.getUsernames().containsKey(platform)) {
                    student.getIssues().add("Missing on " + platform + " sheet");
                    warnings.add("Register Number \"" + student.getRegisterNumber() + "\" ("
                            + student.getDisplayName() + ") is missing from the \"" + platform + "\" sheet.");
                } else if (student.getUsernames().get(platform).isEmpty()) {
                    student.getIssues().add("Blank " + platform + " username");
                }
            }
        }
    }

    public String readCell(Row row, int colIdx, DataFormatter formatter) {
        Cell cell = row.getCell(colIdx);
        if (cell == null) {
            return "";
        }
        return normalizeText(formatter.formatCellValue(cell));
    }

    private String normalizeText(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().replaceAll("\\s+", " ");
    }

    public String normalizeKey(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private record SheetRow(String registerNumber, String name, String username) {
    }

    public record HeaderMatch(
            int rowIndex,
            int regIdx,
            int nameIdx,
            int userIdx,
            List<String> foundDisplay
    ) {
    }

    public record PlatformSheetSource(
            Sheet sheet,
            HeaderMatch header,
            boolean fromGeneralSheet
    ) {
    }

    private record HeaderScan(HeaderMatch exactMatch, HeaderMatch bestPartial) {
    }
}
