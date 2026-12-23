package com.cptracker.service;

import com.cptracker.model.ContestSelection;
import com.cptracker.model.ContestStudentResult;
import com.cptracker.model.FetchTaskStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Low-memory streaming StAX patcher for .xlsx workbooks.
 * <p>
 * Copies every ZIP entry unchanged (streaming) except the target worksheet XML(s)
 * and, only when formulas exist, setting fullCalcOnLoad="1" on xl/workbook.xml.
 * Never loads XSSFWorkbook, never mutates sharedStrings.xml or styles.xml,
 * writes new cells as inline strings and numbers, and reuses existing style indexes.
 */
@Service
public class StreamingXlsxPatcher {

    private static final Logger log = LoggerFactory.getLogger(StreamingXlsxPatcher.class);

    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final int MAX_SHARED_STRINGS_BYTES = 10 * 1024 * 1024;
    private static final int MAX_HEADER_SCAN_ROWS = 10;
    private static final int MAX_HEADER_LENGTH = 60;
    private static final double RESULT_COL_WIDTH = 17.88;

    private static final DateTimeFormatter DOT_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DD_MM_YYYY_FORMAT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private static final List<String> REG_NUMBER_ALIASES = List.of(
            "register number", "reg number", "reg no", "register no",
            "registration number", "reg. no", "reg. number"
    );
    private static final List<String> NAME_ALIASES = List.of("name", "student name");
    private static final List<String> GENERIC_USERNAME_ALIASES = List.of(
            "username", "user name", "handle", "user id"
    );
    private static final Set<String> SUMMARY_MARKERS = Set.of("ATTENDED", "NOT ATTENDED", "TOTAL");

    /**
     * Raised when a workbook or sheet uses features this patcher intentionally declines to modify.
     */
    public static class UnsupportedSheetException extends IOException {
        public UnsupportedSheetException(String message) {
            super(message);
        }
    }

    /**
     * Raised during the single-pass scan when onDuplicate="ask" finds existing contest headers.
     */
    public static class DuplicateHeadersException extends IOException {
        private final List<ExcelWriterService.DuplicateHeaderInfo> duplicates;

        public DuplicateHeadersException(List<ExcelWriterService.DuplicateHeaderInfo> duplicates) {
            super("Duplicate contest header(s) already exist in your Excel file.");
            this.duplicates = List.copyOf(duplicates);
        }

        public List<ExcelWriterService.DuplicateHeaderInfo> getDuplicates() {
            return duplicates;
        }
    }

    /**
     * Result metadata returned by a streaming patch run.
     */
    public record PatchReport(
            Path outputFile,
            long contentLength,
            List<String> skippedContests,
            List<String> patchedSheets,
            Map<String, SheetPatchDetail> sheetDetails,
            boolean stylesXmlTouched,
            boolean sharedStringsTouched,
            boolean workbookFullCalcSet,
            List<String> warnings
    ) {
    }

    public record SheetPatchDetail(
            String sheetName,
            String zipEntryPath,
            int headerRowIdx,
            int firstWrittenCol,
            int addedColumnCount,
            int addedMergeCount,
            String reusedHeaderStyle,
            String reusedDataStyle,
            String reusedYesStyle,
            String reusedNoStyle
    ) {
    }

    private record NewCellSpec(int colIdx, String styleIdx, boolean isNumber, String value) {
    }

    public record CellRef(int row0, int col0, boolean absCol, boolean absRow) {
        public String toRef() {
            return (absCol ? "$" : "") + colIndexToLetters(col0) + (absRow ? "$" : "") + (row0 + 1);
        }
    }

    public record MergeRect(
            int firstRow,
            int firstCol,
            int lastRow,
            int lastCol,
            boolean absFirstCol,
            boolean absFirstRow,
            boolean absLastCol,
            boolean absLastRow
    ) {
        public MergeRect(int firstRow, int firstCol, int lastRow, int lastCol) {
            this(firstRow, firstCol, lastRow, lastCol, false, false, false, false);
        }

        public String toRef() {
            String start = (absFirstCol ? "$" : "") + colIndexToLetters(firstCol)
                    + (absFirstRow ? "$" : "") + (firstRow + 1);
            String end = (absLastCol ? "$" : "") + colIndexToLetters(lastCol)
                    + (absLastRow ? "$" : "") + (lastRow + 1);
            return start + ":" + end;
        }

        public MergeRect withLastCol(int newLastCol) {
            return new MergeRect(firstRow, firstCol, lastRow, newLastCol,
                    absFirstCol, absFirstRow, absLastCol, absLastRow);
        }

        boolean coversCol(int col) {
            return col >= firstCol && col <= lastCol;
        }

        boolean contains(int row0, int col0) {
            return row0 >= firstRow && row0 <= lastRow && col0 >= firstCol && col0 <= lastCol;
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

    private record SheetPlan(
            String platform,
            String sheetName,
            String zipEntryPath,
            int headerRowIdx,
            int regIdx,
            int nameIdx,
            int userIdx,
            int maxExistingCol,
            int maxExistingRow,
            int firstWrittenCol,
            int addedColumnCount,
            int maxFinalCol,
            int maxFinalRow,
            boolean hasExistingCols,
            boolean hasExistingMergeCells,
            boolean hasFormulas,
            MergeRect autoFilterRef,
            List<int[]> existingColRanges,
            Map<Integer, List<NewCellSpec>> newCellsByRow0,
            List<MergeRect> newMerges,
            List<Integer> newWidthCols,
            SheetPatchDetail detail
    ) {
    }

    private static class ScanState {
        boolean hasProtection = false;
        boolean hasTableParts = false;
        MergeRect autoFilterRef = null;
        boolean hasFormulas = false;
        boolean hasCols = false;
        boolean hasMergeCells = false;
        int maxRow0 = -1;
        int maxCol0 = -1;
        Set<Integer> occupiedCols = new HashSet<>();
        Set<Integer> hiddenCols = new HashSet<>();
        Set<Integer> sharedFormulaCols = new HashSet<>();
        Map<Integer, String> existingColWidths = new HashMap<>();
        List<int[]> existingColRanges = new ArrayList<>();
        List<MergeRect> merges = new ArrayList<>();
        // Small header rows (0..9) for header detection & duplicate checks
        Map<Integer, Map<Integer, String>> headerRowValues = new HashMap<>();
        Map<Integer, Map<Integer, String>> headerRowStyles = new HashMap<>();
        // Per-row student identity cells: row0 -> col -> text
        Map<Integer, Map<Integer, String>> rowIdentity = new HashMap<>();
        // Per-column sample non-hyperlink styles for accurate reuse from previous attendance/count cols
        Map<Integer, String> yesStyleByCol = new HashMap<>();
        Map<Integer, String> noStyleByCol = new HashMap<>();
        Map<Integer, String> countDataStyleByCol = new HashMap<>();
        // Track sample style indices from existing cells
        String yesStyle = null;
        String noStyle = null;
        String dataStyle = null;
        String errorStyle = null;
        String headerStyle = null;
        String topHeaderStyle = null;
        String attHeaderStyle = null;
        String countHeaderStyle = null;
    }

    private static XMLInputFactory createSafeInputFactory() {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        return factory;
    }

    /**
     * Patches one or more platform sheets in inputFile and writes the updated workbook to outputFile.
     * Input file is never modified.
     */
    public PatchReport patchToFile(
            Path inputFile,
            Path outputFile,
            List<ExcelWriterService.PlatformTaskPair> pairs,
            String duplicateAction
    ) throws IOException {
        boolean askDuplicates = "ask".equalsIgnoreCase(duplicateAction);
        boolean overwriteDuplicates = "overwrite".equalsIgnoreCase(duplicateAction);
        List<ExcelWriterService.DuplicateHeaderInfo> foundDuplicates = new ArrayList<>();
        List<String> skippedContests = new ArrayList<>();
        List<String> patchedSheets = new ArrayList<>();
        Map<String, SheetPatchDetail> sheetDetails = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        boolean anyFormulas = false;

        long tStart = System.nanoTime();
        XMLInputFactory xmlIn = createSafeInputFactory();
        XMLOutputFactory xmlOut = XMLOutputFactory.newInstance();

        try (ZipFile zip = new ZipFile(inputFile.toFile(), StandardCharsets.UTF_8)) {
            Map<String, String> rels = parseWorkbookRels(zip, xmlIn);
            Map<String, String> sheetNameToPath = parseWorkbookSheets(zip, xmlIn, rels);
            List<String> sharedStrings = loadSharedStringsIfPresent(zip, xmlIn);
            Set<String> hyperlinkStyles = loadHyperlinkStyleIndexes(zip, xmlIn);
            long tMeta = System.nanoTime();

            Map<String, SheetPlan> plansByEntryPath = new LinkedHashMap<>();
            for (ExcelWriterService.PlatformTaskPair pair : pairs) {
                String platform = pair.platform();
                String matchedSheetName = findMatchingSheetName(sheetNameToPath.keySet(), platform);
                if (matchedSheetName == null) {
                    throw new UnsupportedSheetException(
                            "No dedicated '" + platform + "' sheet found (creating a new sheet requires POI fallback)."
                    );
                }
                String entryPath = sheetNameToPath.get(matchedSheetName);
                ZipEntry sheetEntry = zip.getEntry(entryPath);
                if (sheetEntry == null) {
                    throw new UnsupportedSheetException("Worksheet XML entry not found: " + entryPath);
                }
                if (plansByEntryPath.containsKey(entryPath)) {
                    throw new UnsupportedSheetException("Duplicate target sheet in same patch request: " + matchedSheetName);
                }

                SheetPlan plan = scanAndPlanSheet(
                        zip, sheetEntry, xmlIn, sharedStrings, hyperlinkStyles,
                        platform, matchedSheetName, entryPath, pair.task(),
                        askDuplicates, overwriteDuplicates, foundDuplicates, skippedContests, warnings
                );
                if (plan != null) {
                    plansByEntryPath.put(entryPath, plan);
                    patchedSheets.add(matchedSheetName);
                    sheetDetails.put(matchedSheetName, plan.detail());
                    if (plan.hasFormulas()) {
                        anyFormulas = true;
                    }
                }
            }

            if (askDuplicates && !foundDuplicates.isEmpty()) {
                log.info("Streaming duplicate check: duplicates={} scan={}ms (single pass, no POI)",
                        foundDuplicates.size(), (System.nanoTime() - tStart) / 1_000_000L);
                throw new DuplicateHeadersException(foundDuplicates);
            }
            long tScan = System.nanoTime();

            boolean hasCalcChain = zip.getEntry("xl/calcChain.xml") != null;
            boolean setFullCalc = anyFormulas || hasCalcChain;
            try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(outputFile), 64 * 1024))) {
                zos.setLevel(Deflater.BEST_SPEED);
                byte[] buffer = new byte[64 * 1024];
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry src = entries.nextElement();
                    String name = src.getName();
                    ZipEntry dst = new ZipEntry(name);
                    zos.putNextEntry(dst);

                    SheetPlan plan = plansByEntryPath.get(name);
                    if (plan != null) {
                        try (InputStream in = new BufferedInputStream(zip.getInputStream(src), 64 * 1024)) {
                            rewriteSheetXml(in, zos, xmlIn, xmlOut, plan);
                        }
                    } else if (setFullCalc && "xl/workbook.xml".equals(name)) {
                        try (InputStream in = new BufferedInputStream(zip.getInputStream(src), 16 * 1024)) {
                            rewriteWorkbookFullCalc(in, zos, xmlIn, xmlOut);
                        }
                    } else {
                        try (InputStream in = new BufferedInputStream(zip.getInputStream(src), 64 * 1024)) {
                            int n;
                            while ((n = in.read(buffer)) >= 0) {
                                zos.write(buffer, 0, n);
                            }
                        }
                    }
                    zos.closeEntry();
                }
            }
            long tEnd = System.nanoTime();
            long outSize = Files.size(outputFile);
            log.info("Streaming patch timings: meta={}ms scan={}ms write={}ms total={}ms sheets={} outSize={}KB",
                    (tMeta - tStart) / 1_000_000L,
                    (tScan - tMeta) / 1_000_000L,
                    (tEnd - tScan) / 1_000_000L,
                    (tEnd - tStart) / 1_000_000L,
                    patchedSheets.size(),
                    outSize / 1024L);

            return new PatchReport(
                    outputFile,
                    outSize,
                    List.copyOf(skippedContests),
                    List.copyOf(patchedSheets),
                    sheetDetails,
                    false, // styles.xml untouched
                    false, // sharedStrings.xml untouched
                    setFullCalc,
                    List.copyOf(warnings)
            );
        } catch (UnsupportedSheetException ex) {
            throw ex;
        } catch (XMLStreamException ex) {
            throw new UnsupportedSheetException("XML streaming error: " + ex.getMessage());
        }
    }

    private SheetPlan scanAndPlanSheet(
            ZipFile zip,
            ZipEntry entry,
            XMLInputFactory xmlIn,
            List<String> sharedStrings,
            Set<String> hyperlinkStyles,
            String platform,
            String sheetName,
            String entryPath,
            FetchTaskStatus task,
            boolean askDuplicates,
            boolean overwriteDuplicates,
            List<ExcelWriterService.DuplicateHeaderInfo> foundDuplicates,
            List<String> skippedContests,
            List<String> warnings
    ) throws IOException, XMLStreamException {
        ScanState state = new ScanState();
        try (InputStream in = new BufferedInputStream(zip.getInputStream(entry))) {
            XMLStreamReader r = xmlIn.createXMLStreamReader(in);
            int curRow0 = -1;
            int curCol0 = -1;
            String curType = null;
            String curStyle = null;
            boolean inValue = false;
            boolean inInlineT = false;
            boolean inFormula = false;
            boolean curHasFormula = false;
            boolean curIsSharedFormula = false;
            StringBuilder textBuf = new StringBuilder();

            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String local = r.getLocalName();
                    switch (local) {
                        case "sheetProtection" -> state.hasProtection = true;
                        case "tableParts" -> state.hasTableParts = true;
                        case "autoFilter" -> {
                            String afRef = r.getAttributeValue(null, "ref");
                            MergeRect parsedAf = parseMergeRef(afRef);
                            if (parsedAf != null) {
                                state.autoFilterRef = parsedAf;
                            }
                        }
                        case "cols" -> state.hasCols = true;
                        case "mergeCells" -> state.hasMergeCells = true;
                        case "col" -> {
                            int min = parseIntAttr(r, "min", -1);
                            int max = parseIntAttr(r, "max", -1);
                            String hidden = r.getAttributeValue(null, "hidden");
                            String widthStr = r.getAttributeValue(null, "width");
                            if (min > 0 && max >= min) {
                                state.existingColRanges.add(new int[]{min, max});
                                if (widthStr != null && !widthStr.isBlank()) {
                                    for (int c = min - 1; c <= max - 1 && c <= 500; c++) {
                                        state.existingColWidths.put(c, widthStr.trim());
                                    }
                                }
                                if ("1".equals(hidden) || "true".equalsIgnoreCase(hidden)) {
                                    for (int c = min - 1; c <= max - 1; c++) {
                                        state.hiddenCols.add(c);
                                    }
                                }
                            }
                        }
                        case "mergeCell" -> {
                            String ref = r.getAttributeValue(null, "ref");
                            MergeRect rect = parseMergeRef(ref);
                            if (rect != null) {
                                state.merges.add(rect);
                                for (int c = rect.firstCol(); c <= rect.lastCol(); c++) {
                                    state.occupiedCols.add(c);
                                    if (c > state.maxCol0) {
                                        state.maxCol0 = c;
                                    }
                                }
                                if (rect.lastRow() > state.maxRow0) {
                                    state.maxRow0 = rect.lastRow();
                                }
                            }
                        }
                        case "row" -> {
                            int rNum = parseIntAttr(r, "r", curRow0 + 2);
                            curRow0 = rNum - 1;
                            if (curRow0 > state.maxRow0) {
                                state.maxRow0 = curRow0;
                            }
                        }
                        case "c" -> {
                            String ref = r.getAttributeValue(null, "r");
                            curCol0 = ref != null ? parseColIndex(ref) : (curCol0 + 1);
                            curType = r.getAttributeValue(null, "t");
                            curStyle = r.getAttributeValue(null, "s");
                            curHasFormula = false;
                            curIsSharedFormula = false;
                            textBuf.setLength(0);
                            if (curCol0 > state.maxCol0) {
                                state.maxCol0 = curCol0;
                            }
                        }
                        case "f" -> {
                            inFormula = true;
                            curHasFormula = true;
                            state.hasFormulas = true;
                            String ft = r.getAttributeValue(null, "t");
                            if ("shared".equals(ft)) {
                                curIsSharedFormula = true;
                            }
                        }
                        case "v" -> {
                            inValue = true;
                            textBuf.setLength(0);
                        }
                        case "t" -> {
                            if ("inlineStr".equals(curType)) {
                                inInlineT = true;
                            }
                        }
                        default -> {
                        }
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if (inValue || inInlineT) {
                        textBuf.append(r.getText());
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String local = r.getLocalName();
                    switch (local) {
                        case "f" -> inFormula = false;
                        case "v" -> inValue = false;
                        case "t" -> inInlineT = false;
                        case "c" -> {
                            String resolved = resolveCellText(curType, textBuf.toString(), sharedStrings);
                            boolean nonEmpty = curHasFormula || (resolved != null && !resolved.trim().isEmpty());
                            if (nonEmpty && curCol0 >= 0) {
                                state.occupiedCols.add(curCol0);
                                if (curIsSharedFormula) {
                                    state.sharedFormulaCols.add(curCol0);
                                }
                                if (curRow0 >= 0 && curRow0 < MAX_HEADER_SCAN_ROWS) {
                                    state.headerRowValues
                                            .computeIfAbsent(curRow0, ignored -> new HashMap<>())
                                            .put(curCol0, resolved != null ? resolved.trim() : "");
                                    if (curStyle != null) {
                                        state.headerRowStyles
                                                .computeIfAbsent(curRow0, ignored -> new HashMap<>())
                                                .put(curCol0, curStyle);
                                    }
                                }
                                // Keep only first 10 columns for student identity matching (low memory!)
                                if (curRow0 >= 0 && curCol0 <= 9) {
                                    state.rowIdentity
                                            .computeIfAbsent(curRow0, ignored -> new HashMap<>())
                                            .put(curCol0, resolved != null ? resolved.trim() : "");
                                }
                                if (curStyle != null && resolved != null && !hyperlinkStyles.contains(curStyle)) {
                                    String trimmed = resolved.trim();
                                    if ("Yes".equalsIgnoreCase(trimmed)) {
                                        state.yesStyleByCol.putIfAbsent(curCol0, curStyle);
                                        if (state.yesStyle == null) {
                                            state.yesStyle = curStyle;
                                        }
                                    } else if ("No".equalsIgnoreCase(trimmed)) {
                                        state.noStyleByCol.putIfAbsent(curCol0, curStyle);
                                        if (state.noStyle == null) {
                                            state.noStyle = curStyle;
                                        }
                                    } else if ("NA".equalsIgnoreCase(trimmed) || tryParseInt(trimmed) != null) {
                                        state.countDataStyleByCol.putIfAbsent(curCol0, curStyle);
                                    }
                                }
                            }
                            curType = null;
                            curStyle = null;
                            curHasFormula = false;
                            curIsSharedFormula = false;
                        }
                        default -> {
                        }
                    }
                }
            }
            r.close();
        }

        if (state.hasProtection) {
            throw new UnsupportedSheetException("Sheet '" + sheetName + "' is protected.");
        }
        if (state.hasTableParts) {
            throw new UnsupportedSheetException("Sheet '" + sheetName + "' contains an Excel table.");
        }

        // Detect header row + reg/name/user columns
        int[] headerMatch = detectHeaderRow(state.headerRowValues, platform);
        if (headerMatch == null) {
            throw new UnsupportedSheetException("Could not detect required header columns in sheet '" + sheetName + "'.");
        }
        int headerRowIdx = headerMatch[0];
        int regIdx = headerMatch[1];
        int nameIdx = headerMatch[2];
        int userIdx = headerMatch[3];

        // Pick reusable NON-HYPERLINK style indexes from the rightmost previous attendance & count columns
        // (never mutate styles.xml and never reuse blue/underlined handle-column hyperlink styles).
        int prevAttCol = -1;
        int prevCountCol = -1;
        Map<Integer, String> headerVals = state.headerRowValues.getOrDefault(headerRowIdx, Map.of());
        for (Map.Entry<Integer, String> e : headerVals.entrySet()) {
            String norm = normalizeHeader(e.getValue());
            if (norm.contains("attended") && e.getKey() > prevAttCol) {
                prevAttCol = e.getKey();
            } else if (norm.contains("solved") && e.getKey() > prevCountCol) {
                prevCountCol = e.getKey();
            }
        }
        Map<Integer, String> hStyles = state.headerRowStyles.getOrDefault(headerRowIdx, Map.of());
        Map<Integer, String> topStyles = headerRowIdx >= 1
                ? state.headerRowStyles.getOrDefault(headerRowIdx - 1, Map.of())
                : Map.of();

        state.attHeaderStyle = firstNonHyperlink(
                hStyles.get(prevAttCol),
                hStyles.get(regIdx),
                hStyles.get(nameIdx),
                firstNonHyperlinkIn(hStyles.values(), hyperlinkStyles),
                hyperlinkStyles
        );
        state.countHeaderStyle = firstNonHyperlink(
                hStyles.get(prevCountCol),
                state.attHeaderStyle,
                hyperlinkStyles
        );
        state.topHeaderStyle = firstNonHyperlink(
                topStyles.get(prevAttCol),
                topStyles.get(prevCountCol),
                firstNonHyperlinkIn(topStyles.values(), hyperlinkStyles),
                state.attHeaderStyle,
                hyperlinkStyles
        );
        state.headerStyle = state.attHeaderStyle;

        // Data style: prefer rightmost count column's clean non-hyperlink style, then reg/name columns
        state.dataStyle = firstNonHyperlink(
                state.countDataStyleByCol.get(prevCountCol),
                firstNonHyperlinkIn(state.countDataStyleByCol.values(), hyperlinkStyles),
                state.headerRowStyles.getOrDefault(headerRowIdx + 1, Map.of()).get(regIdx),
                state.headerRowStyles.getOrDefault(headerRowIdx + 1, Map.of()).get(nameIdx),
                hyperlinkStyles
        );
        if (state.dataStyle == null) {
            state.dataStyle = state.headerStyle;
        }

        // Yes / No fills: prefer rightmost previous attendance column so exact green/red-pink fills match
        if (prevAttCol >= 0 && state.yesStyleByCol.containsKey(prevAttCol)) {
            state.yesStyle = state.yesStyleByCol.get(prevAttCol);
        }
        if (prevAttCol >= 0 && state.noStyleByCol.containsKey(prevAttCol)) {
            state.noStyle = state.noStyleByCol.get(prevAttCol);
        }
        if (state.yesStyle == null) {
            state.yesStyle = state.dataStyle;
        }
        if (state.noStyle == null) {
            state.noStyle = state.dataStyle;
        }
        state.errorStyle = state.noStyle != null ? state.noStyle : state.dataStyle;

        boolean isContest = "CONTEST".equalsIgnoreCase(task.featureType());
        Set<Integer> reservedCols = new HashSet<>(state.occupiedCols);
        // Treat hidden columns as occupied so we never silently write into a hidden column
        if (!state.hiddenCols.isEmpty()) {
            reservedCols.addAll(state.hiddenCols);
            warnings.add("Sheet '" + sheetName + "' has " + state.hiddenCols.size() + " hidden column(s); skipped them.");
        }

        Map<Integer, List<NewCellSpec>> newCellsByRow0 = new HashMap<>();
        List<MergeRect> newMerges = new ArrayList<>();
        List<Integer> newWidthCols = new ArrayList<>();
        int firstWrittenCol = -1;
        int addedCols = 0;
        int maxFinalCol = state.maxCol0;
        int maxFinalRow = state.maxRow0;

        if (isContest) {
            List<ContestSelection> contests = resolveOrderedContests(platform, task);
            for (ContestSelection contest : contests) {
                ContestHeaderSpec spec = formatContestHeaders(contest.contestDate(), contest.displayTitle());
                int existingCol = findExistingContestColumn(state, headerRowIdx, spec);

                int startCol;
                if (existingCol >= 0) {
                    if (askDuplicates) {
                        foundDuplicates.add(new ExcelWriterService.DuplicateHeaderInfo(
                                platform,
                                contest.contestKey(),
                                contest.displayTitle(),
                                spec.fullAttended(),
                                spec.fullSolved(),
                                existingCol
                        ));
                        continue;
                    }
                    if (!overwriteDuplicates) {
                        skippedContests.add(platform + ": " + spec.fullLabel());
                        continue;
                    }
                    // Overwrite existing two contest columns in place (no duplicate columns, no POI fallback!).
                    startCol = existingCol;
                } else {
                    startCol = findFirstEmptyColumns(reservedCols, 2);
                }

                if (state.sharedFormulaCols.contains(startCol) || state.sharedFormulaCols.contains(startCol + 1)) {
                    throw new UnsupportedSheetException("Shared formula overlaps target column in '" + sheetName + "'.");
                }

                if (firstWrittenCol < 0) {
                    firstWrittenCol = startCol;
                }
                reservedCols.add(startCol);
                reservedCols.add(startCol + 1);
                newWidthCols.add(startCol);
                newWidthCols.add(startCol + 1);
                addedCols += 2;
                maxFinalCol = Math.max(maxFinalCol, startCol + 1);

                // Headers (copy exact styles from previous attendance/count columns)
                if (headerRowIdx >= 1) {
                    addCell(newCellsByRow0, headerRowIdx - 1, startCol, state.topHeaderStyle, false, spec.topLabel());
                    addCell(newCellsByRow0, headerRowIdx - 1, startCol + 1, state.topHeaderStyle, false, "");
                    MergeRect headerMerge = new MergeRect(headerRowIdx - 1, startCol, headerRowIdx - 1, startCol + 1);
                    if (!containsMerge(state.merges, headerMerge) && !containsMerge(newMerges, headerMerge)) {
                        newMerges.add(headerMerge);
                    }

                    addCell(newCellsByRow0, headerRowIdx, startCol, state.attHeaderStyle, false, "ATTENDED\nYES / NO");
                    addCell(newCellsByRow0, headerRowIdx, startCol + 1, state.countHeaderStyle, false, "NO OF\nPROBLEMS\nSOLVED");
                } else {
                    addCell(newCellsByRow0, 0, startCol, state.attHeaderStyle, false, spec.attended());
                    addCell(newCellsByRow0, 0, startCol + 1, state.countHeaderStyle, false, spec.solved());
                }

                // Student rows
                Map<String, ContestStudentResult> byRegNo = indexResultsByRegNo(resolveContestResults(task, contest.contestKey()));
                int firstDataRow = headerRowIdx + 1;
                for (int r0 = firstDataRow; r0 <= state.maxRow0; r0++) {
                    Map<Integer, String> id = state.rowIdentity.get(r0);
                    if (id == null) {
                        continue;
                    }
                    String regNo = id.getOrDefault(regIdx, "");
                    String name = id.getOrDefault(nameIdx, "");
                    String username = id.getOrDefault(userIdx, "");
                    if (regNo.isEmpty() && name.isEmpty() && username.isEmpty()) {
                        continue;
                    }
                    if (regNo.isEmpty() && isSummaryFooterRow(username)) {
                        break;
                    }
                    if (regNo.isEmpty()) {
                        continue;
                    }
                    ContestStudentResult res = byRegNo.get(normalizeKey(regNo));
                    if (res == null) {
                        addCell(newCellsByRow0, r0, startCol, state.errorStyle, false, "Error");
                        addCell(newCellsByRow0, r0, startCol + 1, state.errorStyle, false, "Error");
                    } else {
                        String attendedVal = res.attended() != null ? res.attended() : "Error";
                        boolean isYes = "Yes".equalsIgnoreCase(attendedVal);
                        boolean isNo = "No".equalsIgnoreCase(attendedVal);
                        boolean isAttError = !isYes && !isNo
                                && !"Incomplete".equalsIgnoreCase(attendedVal)
                                && !"Pending".equalsIgnoreCase(attendedVal);
                        String attStyle = isYes ? state.yesStyle
                                : (isNo ? state.noStyle : (isAttError ? state.errorStyle : state.dataStyle));
                        addCell(newCellsByRow0, r0, startCol, attStyle, false, attendedVal);

                        if (isNo) {
                            // Match older columns: write "NA" in the count column when student did not attend.
                            addCell(newCellsByRow0, r0, startCol + 1, state.dataStyle, false, "NA");
                        } else {
                            Integer solvedInt = tryParseInt(res.problemsSolved());
                            if (solvedInt != null) {
                                addCell(newCellsByRow0, r0, startCol + 1, state.dataStyle, true, String.valueOf(solvedInt));
                            } else {
                                String val = res.problemsSolved() != null ? res.problemsSolved() : "Error";
                                String sStyle = "Error".equalsIgnoreCase(val) ? state.errorStyle : state.dataStyle;
                                addCell(newCellsByRow0, r0, startCol + 1, sStyle, false, val);
                            }
                        }
                    }
                    maxFinalRow = Math.max(maxFinalRow, r0);
                }
            }
        } else {
            int startCol = findFirstEmptyColumns(reservedCols, 1);
            if (state.sharedFormulaCols.contains(startCol)) {
                throw new UnsupportedSheetException("Shared formula overlaps target column in '" + sheetName + "'.");
            }
            firstWrittenCol = startCol;
            newWidthCols.add(startCol);
            addedCols = 1;
            maxFinalCol = Math.max(maxFinalCol, startCol);

            String startIso = task.contestDate() != null ? task.contestDate().trim() : "";
            String endIso = task.endDate() != null ? task.endDate().trim() : "";
            boolean isRange = "RANGE".equalsIgnoreCase(task.featureType()) && !endIso.isEmpty() && !endIso.equals(startIso);
            if (headerRowIdx >= 1) {
                String dotStart = formatDotDate(startIso);
                String dotEnd = formatDotDate(endIso);
                addCell(newCellsByRow0, headerRowIdx - 1, startCol, state.headerStyle, false,
                        isRange ? "DATE: " + dotStart + " to " + dotEnd : "DATE: " + dotStart);
                addCell(newCellsByRow0, headerRowIdx, startCol, state.headerStyle, false, "NO OF\nPROBLEMS\nSOLVED");
            } else {
                addCell(newCellsByRow0, 0, startCol, state.headerStyle, false,
                        isRange ? startIso + " to " + endIso + " Solved" : startIso + " Solved");
            }

            Map<String, ContestStudentResult> byRegNo = indexResultsByRegNo(task.results());
            for (int r0 = headerRowIdx + 1; r0 <= state.maxRow0; r0++) {
                Map<Integer, String> id = state.rowIdentity.get(r0);
                if (id == null) {
                    continue;
                }
                String regNo = id.getOrDefault(regIdx, "");
                String name = id.getOrDefault(nameIdx, "");
                String username = id.getOrDefault(userIdx, "");
                if (regNo.isEmpty() && name.isEmpty() && username.isEmpty()) {
                    continue;
                }
                if (regNo.isEmpty() && isSummaryFooterRow(username)) {
                    break;
                }
                if (regNo.isEmpty()) {
                    continue;
                }
                ContestStudentResult res = byRegNo.get(normalizeKey(regNo));
                Integer solvedInt = res != null ? tryParseInt(res.problemsSolved()) : null;
                if (solvedInt != null) {
                    addCell(newCellsByRow0, r0, startCol, state.dataStyle, true, String.valueOf(solvedInt));
                } else {
                    String val = res != null && res.problemsSolved() != null ? res.problemsSolved() : "Error";
                    addCell(newCellsByRow0, r0, startCol, state.dataStyle, false, val);
                }
            }
        }

        if (addedCols == 0) {
            return null;
        }

        // Sort each row's new cells strictly by ascending column index (OOXML requirement)
        for (List<NewCellSpec> list : newCellsByRow0.values()) {
            list.sort(Comparator.comparingInt(NewCellSpec::colIdx));
        }

        SheetPatchDetail detail = new SheetPatchDetail(
                sheetName,
                entryPath,
                headerRowIdx,
                firstWrittenCol,
                addedCols,
                newMerges.size(),
                state.headerStyle,
                state.dataStyle,
                state.yesStyle,
                state.noStyle
        );

        MergeRect extendedAutoFilter = null;
        if (state.autoFilterRef != null) {
            int afLastCol = Math.max(state.autoFilterRef.lastCol(), maxFinalCol);
            extendedAutoFilter = state.autoFilterRef.withLastCol(afLastCol);
        }

        return new SheetPlan(
                platform, sheetName, entryPath, headerRowIdx, regIdx, nameIdx, userIdx,
                state.maxCol0, state.maxRow0, firstWrittenCol, addedCols,
                maxFinalCol, maxFinalRow, state.hasCols, state.hasMergeCells, state.hasFormulas,
                extendedAutoFilter,
                state.existingColRanges, newCellsByRow0, newMerges, newWidthCols, detail
        );
    }

    private void rewriteSheetXml(
            InputStream in,
            OutputStream out,
            XMLInputFactory xmlIn,
            XMLOutputFactory xmlOut,
            SheetPlan plan
    ) throws XMLStreamException {
        XMLStreamReader r = xmlIn.createXMLStreamReader(in);
        XMLStreamWriter w = xmlOut.createXMLStreamWriter(out, StandardCharsets.UTF_8.name());

        boolean wroteCols = false;
        boolean wroteMerges = false;
        int curRow0 = -1;
        String newDimRef = "A1:" + colIndexToLetters(Math.max(0, plan.maxFinalCol())) + (Math.max(0, plan.maxFinalRow()) + 1);
        List<Integer> safeWidthCols = filterSafeWidthCols(plan.newWidthCols(), plan.existingColRanges());

        // Track remaining target rows in case any row didn't exist yet inside sheetData
        TreeMap<Integer, List<NewCellSpec>> pendingRows = new TreeMap<>(plan.newCellsByRow0());
        // Track pending new cells for the CURRENT row, strictly sorted by ascending colIdx
        TreeMap<Integer, NewCellSpec> currentRowPending = null;
        int currentCellCol0 = -1;
        int skipDepth = 0;

        while (r.hasNext()) {
            int ev = r.next();
            if (skipDepth > 0) {
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    skipDepth++;
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    skipDepth--;
                }
                continue;
            }
            switch (ev) {
                case XMLStreamConstants.START_DOCUMENT -> w.writeStartDocument("UTF-8", "1.0");
                case XMLStreamConstants.START_ELEMENT -> {
                    String local = r.getLocalName();
                    if ("dimension".equals(local)) {
                        writeStartElementWithAttrs(r, w, Map.of("ref", newDimRef));
                    } else if ("sheetData".equals(local)) {
                        if (!plan.hasExistingCols() && !wroteCols && !safeWidthCols.isEmpty()) {
                            w.writeStartElement(MAIN_NS, "cols");
                            writeNewColEntries(w, safeWidthCols);
                            w.writeEndElement();
                            wroteCols = true;
                        }
                        writeStartElementWithAttrs(r, w, Map.of());
                    } else if ("row".equals(local)) {
                        int rNum = parseIntAttr(r, "r", curRow0 + 2);
                        curRow0 = rNum - 1;
                        currentCellCol0 = -1;
                        // Emit any missing target rows that belong before this row
                        while (!pendingRows.isEmpty() && pendingRows.firstKey() < curRow0) {
                            Map.Entry<Integer, List<NewCellSpec>> missing = pendingRows.pollFirstEntry();
                            writeSyntheticRow(w, missing.getKey(), missing.getValue());
                        }
                        List<NewCellSpec> rowList = pendingRows.remove(curRow0);
                        if (rowList != null && !rowList.isEmpty()) {
                            currentRowPending = new TreeMap<>();
                            for (NewCellSpec cell : rowList) {
                                currentRowPending.put(cell.colIdx(), cell);
                            }
                        } else {
                            currentRowPending = null;
                        }
                        String spans = r.getAttributeValue(null, "spans");
                        if (spans != null && currentRowPending != null) {
                            int firstSpan = 1;
                            int colon = spans.indexOf(':');
                            if (colon > 0) {
                                try {
                                    firstSpan = Integer.parseInt(spans.substring(0, colon));
                                } catch (NumberFormatException ignored) {
                                    firstSpan = 1;
                                }
                            }
                            String newSpans = firstSpan + ":" + (plan.maxFinalCol() + 1);
                            writeStartElementWithAttrs(r, w, Map.of("spans", newSpans));
                        } else {
                            writeStartElementWithAttrs(r, w, Map.of());
                        }
                    } else if ("c".equals(local)) {
                        String ref = r.getAttributeValue(null, "r");
                        int col0 = ref != null ? parseColIndex(ref) : (currentCellCol0 + 1);
                        currentCellCol0 = col0;
                        if (currentRowPending != null && !currentRowPending.isEmpty()) {
                            // Emit all pending new cells strictly BEFORE this existing cell column
                            while (!currentRowPending.isEmpty() && currentRowPending.firstKey() < col0) {
                                NewCellSpec before = currentRowPending.pollFirstEntry().getValue();
                                writeNewCell(w, curRow0, before);
                            }
                            // If this existing cell occupies the exact target column, REPLACE it (never duplicate!)
                            NewCellSpec replacement = currentRowPending.remove(col0);
                            if (replacement != null) {
                                writeNewCell(w, curRow0, replacement);
                                skipDepth = 1;
                                break;
                            }
                        }
                        writeStartElementWithAttrs(r, w, Map.of());
                    } else if ("mergeCells".equals(local)) {
                        int existingCount = parseIntAttr(r, "count", 0);
                        int newCount = existingCount + plan.newMerges().size();
                        writeStartElementWithAttrs(r, w, Map.of("count", String.valueOf(newCount)));
                    } else if ("autoFilter".equals(local) && plan.autoFilterRef() != null) {
                        writeStartElementWithAttrs(r, w, Map.of("ref", plan.autoFilterRef().toRef()));
                    } else {
                        writeStartElementWithAttrs(r, w, Map.of());
                    }
                }
                case XMLStreamConstants.CHARACTERS -> w.writeCharacters(r.getTextCharacters(), r.getTextStart(), r.getTextLength());
                case XMLStreamConstants.CDATA -> w.writeCData(r.getText());
                case XMLStreamConstants.END_ELEMENT -> {
                    String local = r.getLocalName();
                    if ("cols".equals(local) && !wroteCols && !safeWidthCols.isEmpty()) {
                        writeNewColEntries(w, safeWidthCols);
                        wroteCols = true;
                        w.writeEndElement();
                    } else if ("row".equals(local)) {
                        if (currentRowPending != null && !currentRowPending.isEmpty()) {
                            for (NewCellSpec cell : currentRowPending.values()) {
                                writeNewCell(w, curRow0, cell);
                            }
                        }
                        currentRowPending = null;
                        w.writeEndElement();
                    } else if ("sheetData".equals(local)) {
                        // Emit any remaining synthetic rows after the last existing row
                        while (!pendingRows.isEmpty()) {
                            Map.Entry<Integer, List<NewCellSpec>> missing = pendingRows.pollFirstEntry();
                            writeSyntheticRow(w, missing.getKey(), missing.getValue());
                        }
                        w.writeEndElement();
                        if (!plan.hasExistingMergeCells() && !wroteMerges && !plan.newMerges().isEmpty()) {
                            w.writeStartElement(MAIN_NS, "mergeCells");
                            w.writeAttribute("count", String.valueOf(plan.newMerges().size()));
                            for (MergeRect m : plan.newMerges()) {
                                w.writeEmptyElement(MAIN_NS, "mergeCell");
                                w.writeAttribute("ref", m.toRef());
                            }
                            w.writeEndElement();
                            wroteMerges = true;
                        }
                    } else if ("mergeCells".equals(local) && !wroteMerges && !plan.newMerges().isEmpty()) {
                        for (MergeRect m : plan.newMerges()) {
                            w.writeEmptyElement(MAIN_NS, "mergeCell");
                            w.writeAttribute("ref", m.toRef());
                        }
                        wroteMerges = true;
                        w.writeEndElement();
                    } else {
                        w.writeEndElement();
                    }
                }
                case XMLStreamConstants.END_DOCUMENT -> w.writeEndDocument();
                default -> {
                }
            }
        }
        w.flush();
        w.close();
        r.close();
    }

    private void rewriteWorkbookFullCalc(
            InputStream in,
            OutputStream out,
            XMLInputFactory xmlIn,
            XMLOutputFactory xmlOut
    ) throws XMLStreamException {
        XMLStreamReader r = xmlIn.createXMLStreamReader(in);
        XMLStreamWriter w = xmlOut.createXMLStreamWriter(out, StandardCharsets.UTF_8.name());
        boolean sawCalcPr = false;
        while (r.hasNext()) {
            int ev = r.next();
            switch (ev) {
                case XMLStreamConstants.START_DOCUMENT -> w.writeStartDocument("UTF-8", "1.0");
                case XMLStreamConstants.START_ELEMENT -> {
                    if ("calcPr".equals(r.getLocalName())) {
                        sawCalcPr = true;
                        writeStartElementWithAttrs(r, w, Map.of("fullCalcOnLoad", "1"));
                    } else {
                        writeStartElementWithAttrs(r, w, Map.of());
                    }
                }
                case XMLStreamConstants.CHARACTERS -> w.writeCharacters(r.getTextCharacters(), r.getTextStart(), r.getTextLength());
                case XMLStreamConstants.CDATA -> w.writeCData(r.getText());
                case XMLStreamConstants.END_ELEMENT -> {
                    if ("workbook".equals(r.getLocalName()) && !sawCalcPr) {
                        w.writeEmptyElement(MAIN_NS, "calcPr");
                        w.writeAttribute("fullCalcOnLoad", "1");
                    }
                    w.writeEndElement();
                }
                case XMLStreamConstants.END_DOCUMENT -> w.writeEndDocument();
                default -> {
                }
            }
        }
        w.flush();
        w.close();
        r.close();
    }

    private void writeStartElementWithAttrs(
            XMLStreamReader r,
            XMLStreamWriter w,
            Map<String, String> overrides
    ) throws XMLStreamException {
        String prefix = r.getPrefix();
        String ns = r.getNamespaceURI();
        String local = r.getLocalName();
        if (ns != null && !ns.isEmpty()) {
            w.writeStartElement(prefix != null ? prefix : "", local, ns);
        } else {
            w.writeStartElement(local);
        }
        for (int i = 0; i < r.getNamespaceCount(); i++) {
            String nsPrefix = r.getNamespacePrefix(i);
            String nsUri = r.getNamespaceURI(i);
            if (nsPrefix == null || nsPrefix.isEmpty()) {
                w.writeDefaultNamespace(nsUri);
            } else {
                w.writeNamespace(nsPrefix, nsUri);
            }
        }
        Set<String> written = new HashSet<>();
        for (int i = 0; i < r.getAttributeCount(); i++) {
            String attrLocal = r.getAttributeLocalName(i);
            String attrNs = r.getAttributeNamespace(i);
            String attrPrefix = r.getAttributePrefix(i);
            String val = overrides.containsKey(attrLocal) && (attrNs == null || attrNs.isEmpty())
                    ? overrides.get(attrLocal)
                    : r.getAttributeValue(i);
            if (attrNs != null && !attrNs.isEmpty()) {
                w.writeAttribute(attrPrefix != null ? attrPrefix : "", attrNs, attrLocal, val);
            } else {
                w.writeAttribute(attrLocal, val);
                written.add(attrLocal);
            }
        }
        for (Map.Entry<String, String> ov : overrides.entrySet()) {
            if (!written.contains(ov.getKey())) {
                w.writeAttribute(ov.getKey(), ov.getValue());
            }
        }
    }

    private void writeSyntheticRow(XMLStreamWriter w, int row0, List<NewCellSpec> cells) throws XMLStreamException {
        w.writeStartElement(MAIN_NS, "row");
        w.writeAttribute("r", String.valueOf(row0 + 1));
        for (NewCellSpec cell : cells) {
            writeNewCell(w, row0, cell);
        }
        w.writeEndElement();
    }

    private void writeNewCell(XMLStreamWriter w, int row0, NewCellSpec cell) throws XMLStreamException {
        String ref = colIndexToLetters(cell.colIdx()) + (row0 + 1);
        w.writeStartElement(MAIN_NS, "c");
        w.writeAttribute("r", ref);
        if (cell.styleIdx() != null && !cell.styleIdx().isEmpty()) {
            w.writeAttribute("s", cell.styleIdx());
        }
        if (cell.isNumber()) {
            w.writeStartElement(MAIN_NS, "v");
            w.writeCharacters(cell.value());
            w.writeEndElement();
        } else {
            w.writeAttribute("t", "inlineStr");
            w.writeStartElement(MAIN_NS, "is");
            w.writeStartElement(MAIN_NS, "t");
            String text = cell.value() != null ? cell.value() : "";
            if (needsSpacePreserve(text)) {
                w.writeAttribute("xml", "http://www.w3.org/XML/1998/namespace", "space", "preserve");
            }
            w.writeCharacters(text);
            w.writeEndElement();
            w.writeEndElement();
        }
        w.writeEndElement();
    }

    private void writeNewColEntries(XMLStreamWriter w, List<Integer> cols) throws XMLStreamException {
        for (int col0 : cols) {
            int col1 = col0 + 1;
            w.writeEmptyElement(MAIN_NS, "col");
            w.writeAttribute("min", String.valueOf(col1));
            w.writeAttribute("max", String.valueOf(col1));
            w.writeAttribute("width", String.valueOf(RESULT_COL_WIDTH));
            w.writeAttribute("customWidth", "1");
        }
    }

    private List<Integer> filterSafeWidthCols(List<Integer> newCols, List<int[]> existingRanges) {
        List<Integer> safe = new ArrayList<>();
        for (int col0 : newCols) {
            int col1 = col0 + 1;
            boolean overlaps = false;
            for (int[] range : existingRanges) {
                if (col1 >= range[0] && col1 <= range[1]) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                safe.add(col0);
            }
        }
        return safe;
    }

    private Map<String, String> parseWorkbookRels(ZipFile zip, XMLInputFactory xmlIn) throws IOException, XMLStreamException {
        ZipEntry relsEntry = zip.getEntry("xl/_rels/workbook.xml.rels");
        if (relsEntry == null) {
            throw new UnsupportedSheetException("Missing xl/_rels/workbook.xml.rels");
        }
        Map<String, String> map = new HashMap<>();
        try (InputStream in = zip.getInputStream(relsEntry)) {
            XMLStreamReader r = xmlIn.createXMLStreamReader(in);
            while (r.hasNext()) {
                if (r.next() == XMLStreamConstants.START_ELEMENT && "Relationship".equals(r.getLocalName())) {
                    String id = r.getAttributeValue(null, "Id");
                    String target = r.getAttributeValue(null, "Target");
                    if (id != null && target != null) {
                        String norm = target.startsWith("/") ? target.substring(1) : (target.startsWith("xl/") ? target : "xl/" + target);
                        map.put(id, norm);
                    }
                }
            }
            r.close();
        }
        return map;
    }

    private Map<String, String> parseWorkbookSheets(
            ZipFile zip,
            XMLInputFactory xmlIn,
            Map<String, String> rels
    ) throws IOException, XMLStreamException {
        ZipEntry wbEntry = zip.getEntry("xl/workbook.xml");
        if (wbEntry == null) {
            throw new UnsupportedSheetException("Missing xl/workbook.xml");
        }
        Map<String, String> sheets = new LinkedHashMap<>();
        try (InputStream in = zip.getInputStream(wbEntry)) {
            XMLStreamReader r = xmlIn.createXMLStreamReader(in);
            while (r.hasNext()) {
                if (r.next() == XMLStreamConstants.START_ELEMENT && "sheet".equals(r.getLocalName())) {
                    String name = r.getAttributeValue(null, "name");
                    String rId = r.getAttributeValue(REL_NS, "id");
                    if (name != null && rId != null && rels.containsKey(rId)) {
                        sheets.put(name, rels.get(rId));
                    }
                }
            }
            r.close();
        }
        return sheets;
    }

    private List<String> loadSharedStringsIfPresent(ZipFile zip, XMLInputFactory xmlIn) throws IOException, XMLStreamException {
        ZipEntry sstEntry = zip.getEntry("xl/sharedStrings.xml");
        if (sstEntry == null) {
            return List.of();
        }
        if (sstEntry.getSize() > MAX_SHARED_STRINGS_BYTES) {
            throw new UnsupportedSheetException("sharedStrings.xml too large for low-memory scan.");
        }
        List<String> list = new ArrayList<>();
        try (InputStream in = new BufferedInputStream(zip.getInputStream(sstEntry))) {
            XMLStreamReader r = xmlIn.createXMLStreamReader(in);
            boolean inSi = false;
            boolean inT = false;
            StringBuilder sb = new StringBuilder();
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String local = r.getLocalName();
                    if ("si".equals(local)) {
                        inSi = true;
                        sb.setLength(0);
                    } else if (inSi && "t".equals(local)) {
                        inT = true;
                    }
                } else if ((ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) && inT) {
                    sb.append(r.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String local = r.getLocalName();
                    if ("t".equals(local)) {
                        inT = false;
                    } else if ("si".equals(local)) {
                        list.add(sb.toString());
                        inSi = false;
                    }
                }
            }
            r.close();
        }
        return list;
    }

    /**
     * Reads xl/styles.xml read-only to identify cellXfs style indexes whose font has underline
     * or a hyperlink blue colour, so newly written cells never accidentally inherit link styling.
     * Never modifies styles.xml.
     */
    private Set<String> loadHyperlinkStyleIndexes(ZipFile zip, XMLInputFactory xmlIn) {
        ZipEntry stylesEntry = zip.getEntry("xl/styles.xml");
        if (stylesEntry == null || stylesEntry.getSize() > 5 * 1024 * 1024) {
            return Set.of();
        }
        Set<String> hyperlinkStyles = new HashSet<>();
        try (InputStream in = new BufferedInputStream(zip.getInputStream(stylesEntry))) {
            XMLStreamReader r = xmlIn.createXMLStreamReader(in);
            boolean inFonts = false;
            boolean inFont = false;
            boolean inCellXfs = false;
            int fontIdx = -1;
            int xfIdx = -1;
            Set<Integer> hyperlinkFonts = new HashSet<>();
            boolean curFontUnderline = false;
            boolean curFontLinkBlue = false;

            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String local = r.getLocalName();
                    if ("fonts".equals(local)) {
                        inFonts = true;
                        fontIdx = -1;
                    } else if (inFonts && "font".equals(local)) {
                        inFont = true;
                        fontIdx++;
                        curFontUnderline = false;
                        curFontLinkBlue = false;
                    } else if (inFont && "u".equals(local)) {
                        String uVal = r.getAttributeValue(null, "val");
                        if (!"none".equalsIgnoreCase(uVal)) {
                            curFontUnderline = true;
                        }
                    } else if (inFont && "color".equals(local)) {
                        String rgb = r.getAttributeValue(null, "rgb");
                        if (rgb != null && isHyperlinkBlueRgb(rgb)) {
                            curFontLinkBlue = true;
                        }
                    } else if ("cellXfs".equals(local)) {
                        inCellXfs = true;
                        xfIdx = -1;
                    } else if (inCellXfs && "xf".equals(local)) {
                        xfIdx++;
                        int fid = parseIntAttr(r, "fontId", -1);
                        if (hyperlinkFonts.contains(fid)) {
                            hyperlinkStyles.add(String.valueOf(xfIdx));
                        }
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String local = r.getLocalName();
                    if ("font".equals(local) && inFont) {
                        if (curFontUnderline || curFontLinkBlue) {
                            hyperlinkFonts.add(fontIdx);
                        }
                        inFont = false;
                    } else if ("fonts".equals(local)) {
                        inFonts = false;
                    } else if ("cellXfs".equals(local)) {
                        inCellXfs = false;
                    }
                }
            }
            r.close();
        } catch (Exception ignored) {
            return Set.of();
        }
        return hyperlinkStyles;
    }

    private static boolean isHyperlinkBlueRgb(String rawRgb) {
        String s = rawRgb.trim().toUpperCase(Locale.ROOT);
        if (s.length() == 8) {
            s = s.substring(2);
        }
        return "0000FF".equals(s) || "0563C1".equals(s) || "1155CC".equals(s)
                || "467886".equals(s) || "0066CC".equals(s) || "0000EE".equals(s);
    }

    private static String firstNonHyperlink(
            String c1, String c2, String c3, String c4, Set<String> hyperlinkStyles
    ) {
        for (String c : new String[]{c1, c2, c3, c4}) {
            if (c != null && !c.isEmpty() && !hyperlinkStyles.contains(c)) {
                return c;
            }
        }
        return null;
    }

    private static String firstNonHyperlink(
            String c1, String c2, String c3, Set<String> hyperlinkStyles
    ) {
        return firstNonHyperlink(c1, c2, c3, null, hyperlinkStyles);
    }

    private static String firstNonHyperlink(
            String c1, String c2, Set<String> hyperlinkStyles
    ) {
        return firstNonHyperlink(c1, c2, null, null, hyperlinkStyles);
    }

    private static String firstNonHyperlinkIn(
            java.util.Collection<String> candidates, Set<String> hyperlinkStyles
    ) {
        for (String c : candidates) {
            if (c != null && !c.isEmpty() && !hyperlinkStyles.contains(c)) {
                return c;
            }
        }
        return null;
    }

    private String findMatchingSheetName(Set<String> sheetNames, String platform) {
        String target = normalizeHeader(platform);
        for (String name : sheetNames) {
            if (normalizeHeader(name).equals(target)) {
                return name;
            }
        }
        for (String name : sheetNames) {
            if (normalizeHeader(name).contains(target)) {
                return name;
            }
        }
        return null;
    }

    private int[] detectHeaderRow(Map<Integer, Map<Integer, String>> headerRowValues, String platform) {
        String platformLower = platform.toLowerCase(Locale.ROOT);
        List<String> userAliases = List.of(
                platformLower + " id",
                platformLower + " username",
                platformLower + " handle",
                "username", "user name", "handle", "user id"
        );
        for (int r0 = 0; r0 < MAX_HEADER_SCAN_ROWS; r0++) {
            Map<Integer, String> row = headerRowValues.get(r0);
            if (row == null) {
                continue;
            }
            Map<String, Integer> found = new HashMap<>();
            for (Map.Entry<Integer, String> e : row.entrySet()) {
                String norm = normalizeHeader(e.getValue());
                if (!norm.isEmpty()) {
                    found.putIfAbsent(norm, e.getKey());
                }
            }
            int regIdx = findFirstAliasCol(found, REG_NUMBER_ALIASES);
            int nameIdx = findFirstAliasCol(found, NAME_ALIASES);
            int userIdx = findFirstAliasCol(found, userAliases);
            if (regIdx >= 0 && nameIdx >= 0 && userIdx >= 0) {
                return new int[]{r0, regIdx, nameIdx, userIdx};
            }
        }
        return null;
    }

    private static int findFirstAliasCol(Map<String, Integer> found, List<String> aliases) {
        for (String alias : aliases) {
            Integer idx = found.get(alias);
            if (idx != null) {
                return idx;
            }
        }
        return -1;
    }

    private int findExistingContestColumn(ScanState state, int headerRowIdx, ContestHeaderSpec spec) {
        int rowIdx = headerRowIdx >= 1 ? headerRowIdx - 1 : 0;
        Map<Integer, String> row = state.headerRowValues.get(rowIdx);
        if (row == null || row.isEmpty()) {
            return -1;
        }
        String normShort = normalizeHeader(spec.attended());
        String normFull = normalizeHeader(spec.fullAttended());
        String normTopShort = normalizeHeader(spec.topLabel());
        String normTopFull = normalizeHeader(spec.fullTopLabel());
        String normLegacyDot = normalizeHeader(spec.legacyDotTopLabel());

        for (Map.Entry<Integer, String> e : row.entrySet()) {
            String cellText = normalizeHeader(e.getValue());
            if (cellText.isEmpty()) {
                continue;
            }
            if (headerRowIdx >= 1) {
                if (cellText.equals(normTopShort)
                        || cellText.equals(normTopFull)
                        || (!normLegacyDot.isEmpty() && cellText.equals(normLegacyDot))) {
                    return e.getKey();
                }
            } else if (cellText.equals(normShort) || cellText.equals(normFull)) {
                return e.getKey();
            }
        }
        return -1;
    }

    private static int findFirstEmptyColumns(Set<Integer> occupiedCols, int count) {
        int col = 0;
        while (true) {
            boolean allEmpty = true;
            for (int offset = 0; offset < count; offset++) {
                if (occupiedCols.contains(col + offset)) {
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

    private static boolean containsMerge(List<MergeRect> merges, MergeRect target) {
        for (MergeRect m : merges) {
            if (m.firstRow() == target.firstRow()
                    && m.firstCol() == target.firstCol()
                    && m.lastRow() == target.lastRow()
                    && m.lastCol() == target.lastCol()) {
                return true;
            }
        }
        return false;
    }

    private static void addCell(
            Map<Integer, List<NewCellSpec>> map,
            int row0,
            int col0,
            String styleIdx,
            boolean isNumber,
            String value
    ) {
        map.computeIfAbsent(row0, ignored -> new ArrayList<>())
                .add(new NewCellSpec(col0, styleIdx, isNumber, value));
    }

    private static String resolveCellText(String type, String raw, List<String> sharedStrings) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw.trim());
                return idx >= 0 && idx < sharedStrings.size() ? sharedStrings.get(idx) : "";
            } catch (NumberFormatException ex) {
                return "";
            }
        }
        return raw;
    }

    private static boolean needsSpacePreserve(String text) {
        return text.startsWith(" ") || text.endsWith(" ") || text.contains("\n") || text.contains("\r") || text.contains("\t");
    }

    /**
     * Shared parser for single Excel cell references (supports relative and absolute forms
     * such as C2, $C$2, $C2, C$2). Returns null if invalid.
     */
    public static CellRef parseCellRef(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        int i = 0;
        boolean absCol = false;
        if (i < s.length() && s.charAt(i) == '$') {
            absCol = true;
            i++;
        }
        int col = 0;
        int colStart = i;
        while (i < s.length()) {
            char ch = s.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                col = col * 26 + (ch - 'A' + 1);
                i++;
            } else if (ch >= 'a' && ch <= 'z') {
                col = col * 26 + (ch - 'a' + 1);
                i++;
            } else {
                break;
            }
        }
        if (i == colStart) {
            return null;
        }
        boolean absRow = false;
        if (i < s.length() && s.charAt(i) == '$') {
            absRow = true;
            i++;
        }
        if (i >= s.length()) {
            return null;
        }
        int rowStart = i;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
            i++;
        }
        if (i == rowStart || i != s.length()) {
            return null;
        }
        try {
            int row1 = Integer.parseInt(s.substring(rowStart));
            if (row1 <= 0) {
                return null;
            }
            return new CellRef(row1 - 1, col - 1, absCol, absRow);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * Shared parser for Excel single-cell or range references (C2, $C$2, A1:D5, $A$1:$D$67).
     * Preserves $ anchor flags so rewriting keeps original absolute markers intact.
     */
    public static MergeRect parseRangeRef(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        int colon = s.indexOf(':');
        if (colon < 0) {
            CellRef single = parseCellRef(s);
            if (single == null) {
                return null;
            }
            return new MergeRect(
                    single.row0(), single.col0(), single.row0(), single.col0(),
                    single.absCol(), single.absRow(), single.absCol(), single.absRow()
            );
        }
        if (s.indexOf(':', colon + 1) >= 0) {
            return null;
        }
        CellRef start = parseCellRef(s.substring(0, colon));
        CellRef end = parseCellRef(s.substring(colon + 1));
        if (start == null || end == null) {
            return null;
        }
        return new MergeRect(
                start.row0(), start.col0(), end.row0(), end.col0(),
                start.absCol(), start.absRow(), end.absCol(), end.absRow()
        );
    }

    private static int parseColIndex(String cellRef) {
        CellRef ref = parseCellRef(cellRef);
        return ref != null ? ref.col0() : -1;
    }

    private static int parseRowIndex(String cellRef) {
        CellRef ref = parseCellRef(cellRef);
        return ref != null ? ref.row0() : -1;
    }

    private static MergeRect parseMergeRef(String ref) {
        return parseRangeRef(ref);
    }

    public static String colIndexToLetters(int colIdx) {
        StringBuilder sb = new StringBuilder();
        int n = colIdx + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.append((char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.reverse().toString();
    }

    private static int parseIntAttr(XMLStreamReader r, String name, int fallback) {
        String val = r.getAttributeValue(null, name);
        if (val == null || val.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static boolean matchesAny(String norm, List<String> aliases) {
        for (String a : aliases) {
            if (norm.equals(a)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeHeader(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replace('\u2026', ' ')
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private static String normalizeKey(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isSummaryFooterRow(String username) {
        if (username == null) {
            return false;
        }
        return SUMMARY_MARKERS.contains(username.trim().toUpperCase(Locale.ROOT));
    }

    private static Integer tryParseInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<ContestSelection> resolveOrderedContests(String platform, FetchTaskStatus task) {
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

    private static List<ContestStudentResult> resolveContestResults(FetchTaskStatus task, String contestKey) {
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

    private static Map<String, ContestStudentResult> indexResultsByRegNo(List<ContestStudentResult> results) {
        Map<String, ContestStudentResult> byRegNo = new HashMap<>();
        if (results != null) {
            for (ContestStudentResult res : results) {
                byRegNo.put(normalizeKey(res.registerNumber()), res);
            }
        }
        return byRegNo;
    }

    private static ContestHeaderSpec formatContestHeaders(String contestDate, String contestName) {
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

    private static String formatDotDate(String isoDate) {
        if (isoDate.isEmpty()) {
            return "";
        }
        try {
            return LocalDate.parse(isoDate).format(DOT_DATE_FORMAT);
        } catch (DateTimeParseException ex) {
            return isoDate;
        }
    }

    private static String formatDdMmYyyy(String isoDate) {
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
}
