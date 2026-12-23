package com.cptracker.service;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Shared style definition & XML appender for ALL platforms (Codeforces, LeetCode, CodeChef).
 * <p>
 * Appends exact Times New Roman result styles directly onto xl/styles.xml while leaving every
 * existing font, fill, border, and cellXfs index untouched so original sheet cells never change.
 */
public final class ExcelResultStyles {

    public static final String FONT_NAME = "Times New Roman";
    public static final int FONT_SIZE_PT = 11;
    public static final String FILL_YES_HEX = "FFB7E1CD";    // Light green (#B7E1CD)
    public static final String FILL_NO_HEX = "FFF4CCCC";     // Light red   (#F4CCCC)
    public static final String FILL_ERROR_HEX = "FFC00000";  // Dark red    (#C00000)
    public static final String COLOR_WHITE_HEX = "FFFFFFFF";
    public static final String COLOR_BLACK_HEX = "FF000000";

    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";

    private ExcelResultStyles() {
    }

    /**
     * Exact style indexes appended to xl/styles.xml for the current workbook write.
     */
    public record StyleIndexes(
            String headerStyle,
            String yesStyle,
            String noStyle,
            String valueStyle,
            String errorStyle,
            String idStyle
    ) {
    }

    public record StyledXmlResult(byte[] stylesXmlBytes, StyleIndexes indexes) {
    }

    /**
     * Appends the 6 shared platform result styles to an existing xl/styles.xml without modifying
     * any existing style index (0..N-1). Works identically for Codeforces, LeetCode, and CodeChef.
     */
    public static StyledXmlResult appendResultStyles(InputStream existingStylesXml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        Document doc = dbf.newDocumentBuilder().parse(existingStylesXml);
        Element root = doc.getDocumentElement();
        String ns = root.getNamespaceURI() != null && !root.getNamespaceURI().isEmpty()
                ? root.getNamespaceURI()
                : MAIN_NS;

        // 1. Append 3 Times New Roman fonts (plain black, bold black, bold white)
        Element fonts = findOrCreateSection(doc, root, ns, "fonts", "numFmts");
        int baseFontIdx = countDirectChildren(fonts, "font");
        int fontPlainIdx = baseFontIdx;
        int fontBoldBlackIdx = baseFontIdx + 1;
        int fontBoldWhiteIdx = baseFontIdx + 2;
        fonts.appendChild(buildFont(doc, ns, false, COLOR_BLACK_HEX));
        fonts.appendChild(buildFont(doc, ns, true, COLOR_BLACK_HEX));
        fonts.appendChild(buildFont(doc, ns, true, COLOR_WHITE_HEX));
        fonts.setAttribute("count", String.valueOf(baseFontIdx + 3));

        // 2. Append 3 solid fills (#B7E1CD green, #F4CCCC light red, #C00000 dark red)
        Element fills = findOrCreateSection(doc, root, ns, "fills", "fonts");
        int baseFillIdx = countDirectChildren(fills, "fill");
        int fillYesIdx = baseFillIdx;
        int fillNoIdx = baseFillIdx + 1;
        int fillErrorIdx = baseFillIdx + 2;
        fills.appendChild(buildSolidFill(doc, ns, FILL_YES_HEX));
        fills.appendChild(buildSolidFill(doc, ns, FILL_NO_HEX));
        fills.appendChild(buildSolidFill(doc, ns, FILL_ERROR_HEX));
        fills.setAttribute("count", String.valueOf(baseFillIdx + 3));

        // 3. Append 1 thin-all-sides border
        Element borders = findOrCreateSection(doc, root, ns, "borders", "fills");
        int thinBorderIdx = countDirectChildren(borders, "border");
        borders.appendChild(buildThinBorder(doc, ns));
        borders.setAttribute("count", String.valueOf(thinBorderIdx + 1));

        // 4. Append 6 cellXfs styles (header, yes, no, value, error, id)
        Element cellXfs = findOrCreateSection(doc, root, ns, "cellXfs", "cellStyleXfs");
        int baseXfIdx = countDirectChildren(cellXfs, "xf");

        cellXfs.appendChild(buildXf(doc, ns, fontBoldBlackIdx, 0, thinBorderIdx, "center", "center", true));
        cellXfs.appendChild(buildXf(doc, ns, fontPlainIdx, fillYesIdx, thinBorderIdx, "center", "center", false));
        cellXfs.appendChild(buildXf(doc, ns, fontPlainIdx, fillNoIdx, thinBorderIdx, "center", "center", false));
        cellXfs.appendChild(buildXf(doc, ns, fontPlainIdx, 0, thinBorderIdx, "center", "center", false));
        cellXfs.appendChild(buildXf(doc, ns, fontBoldWhiteIdx, fillErrorIdx, thinBorderIdx, "center", "center", false));
        cellXfs.appendChild(buildXf(doc, ns, fontPlainIdx, 0, thinBorderIdx, "left", "center", false));
        cellXfs.setAttribute("count", String.valueOf(baseXfIdx + 6));

        StyleIndexes indexes = new StyleIndexes(
                String.valueOf(baseXfIdx),
                String.valueOf(baseXfIdx + 1),
                String.valueOf(baseXfIdx + 2),
                String.valueOf(baseXfIdx + 3),
                String.valueOf(baseXfIdx + 4),
                String.valueOf(baseXfIdx + 5)
        );

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Transformer tf = TransformerFactory.newInstance().newTransformer();
        tf.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        tf.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
        tf.transform(new DOMSource(doc), new StreamResult(out));
        return new StyledXmlResult(out.toByteArray(), indexes);
    }

    /**
     * Classifies a single cell result value into the shared Excel formatting rule:
     * - "Yes" -> light green (#B7E1CD)
     * - "No"  -> light red (#F4CCCC) and count column ALWAYS "NA"
     * - Any error / missing / incomplete / pending -> "Error" in BOTH columns with #C00000 + white bold text
     */
    public static boolean isSuccessYes(String attended) {
        return attended != null && "Yes".equalsIgnoreCase(attended.trim());
    }

    public static boolean isSuccessNo(String attended) {
        return attended != null && "No".equalsIgnoreCase(attended.trim());
    }

    private static Element buildFont(Document doc, String ns, boolean bold, String argbColor) {
        Element font = doc.createElementNS(ns, "font");
        if (bold) {
            font.appendChild(doc.createElementNS(ns, "b"));
        }
        Element sz = doc.createElementNS(ns, "sz");
        sz.setAttribute("val", String.valueOf(FONT_SIZE_PT));
        font.appendChild(sz);

        Element color = doc.createElementNS(ns, "color");
        color.setAttribute("rgb", argbColor);
        font.appendChild(color);

        Element name = doc.createElementNS(ns, "name");
        name.setAttribute("val", FONT_NAME);
        font.appendChild(name);
        return font;
    }

    private static Element buildSolidFill(Document doc, String ns, String argb) {
        Element fill = doc.createElementNS(ns, "fill");
        Element patternFill = doc.createElementNS(ns, "patternFill");
        patternFill.setAttribute("patternType", "solid");
        Element fg = doc.createElementNS(ns, "fgColor");
        fg.setAttribute("rgb", argb);
        patternFill.appendChild(fg);
        Element bg = doc.createElementNS(ns, "bgColor");
        bg.setAttribute("indexed", "64");
        patternFill.appendChild(bg);
        fill.appendChild(patternFill);
        return fill;
    }

    private static Element buildThinBorder(Document doc, String ns) {
        Element border = doc.createElementNS(ns, "border");
        for (String side : new String[]{"left", "right", "top", "bottom"}) {
            Element el = doc.createElementNS(ns, side);
            el.setAttribute("style", "thin");
            Element color = doc.createElementNS(ns, "color");
            color.setAttribute("rgb", COLOR_BLACK_HEX);
            el.appendChild(color);
            border.appendChild(el);
        }
        border.appendChild(doc.createElementNS(ns, "diagonal"));
        return border;
    }

    private static Element buildXf(
            Document doc,
            String ns,
            int fontId,
            int fillId,
            int borderId,
            String hAlign,
            String vAlign,
            boolean wrapText
    ) {
        Element xf = doc.createElementNS(ns, "xf");
        xf.setAttribute("numFmtId", "0");
        xf.setAttribute("fontId", String.valueOf(fontId));
        xf.setAttribute("fillId", String.valueOf(fillId));
        xf.setAttribute("borderId", String.valueOf(borderId));
        xf.setAttribute("xfId", "0");
        xf.setAttribute("applyFont", "1");
        if (fillId > 0) {
            xf.setAttribute("applyFill", "1");
        }
        xf.setAttribute("applyBorder", "1");
        xf.setAttribute("applyAlignment", "1");

        Element alignment = doc.createElementNS(ns, "alignment");
        alignment.setAttribute("horizontal", hAlign);
        alignment.setAttribute("vertical", vAlign);
        if (wrapText) {
            alignment.setAttribute("wrapText", "1");
        }
        xf.appendChild(alignment);
        return xf;
    }

    private static Element findOrCreateSection(Document doc, Element root, String ns, String localName, String afterLocal) {
        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && localName.equals(n.getLocalName())) {
                return (Element) n;
            }
        }
        Element created = doc.createElementNS(ns, localName);
        created.setAttribute("count", "0");
        Node insertAfter = null;
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && afterLocal.equals(n.getLocalName())) {
                insertAfter = n;
                break;
            }
        }
        if (insertAfter != null && insertAfter.getNextSibling() != null) {
            root.insertBefore(created, insertAfter.getNextSibling());
        } else {
            root.appendChild(created);
        }
        return created;
    }

    private static int countDirectChildren(Element parent, String localName) {
        int count = 0;
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && localName.equals(n.getLocalName())) {
                count++;
            }
        }
        return count;
    }
}
