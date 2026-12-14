package com.quotehelper.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 纯 Java 生成 .xlsx（ZIP + XML），不依赖任何第三方库。
 * 断网也能出表。
 */
public final class XlsxBuilder {

    private XlsxBuilder() {}

    public static byte[] build(List<QuoteItem> items, String colName) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(bos);

        put(zos, "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                        + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                        + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                        + "</Types>");

        put(zos, "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                        + "</Relationships>");

        put(zos, "xl/workbook.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                        + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                        + "<bookViews><workbookView xWindow=\"0\" yWindow=\"0\" windowWidth=\"12000\" windowHeight=\"8000\"/></bookViews>"
                        + "<sheets><sheet name=\"报价表\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                        + "</workbook>");

        put(zos, "xl/_rels/workbook.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                        + "</Relationships>");

        put(zos, "xl/styles.xml", STYLES);
        put(zos, "xl/worksheets/sheet1.xml", sheet(items, colName));

        zos.finish();
        zos.close();
        return bos.toByteArray();
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String sheet(List<QuoteItem> items, String colName) {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        b.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        b.append("<cols>")
                .append("<col min=\"1\" max=\"1\" width=\"18\" customWidth=\"1\"/>")
                .append("<col min=\"2\" max=\"2\" width=\"13\" customWidth=\"1\"/>")
                .append("<col min=\"3\" max=\"3\" width=\"9\" customWidth=\"1\"/>")
                .append("<col min=\"4\" max=\"4\" width=\"14\" customWidth=\"1\"/>")
                .append("</cols>");
        b.append("<sheetData>");

        b.append("<row r=\"1\" ht=\"34\" customHeight=\"1\">")
                .append("<c r=\"A1\" s=\"1\" t=\"inlineStr\"><is><t>报价表</t></is></c></row>");

        b.append("<row r=\"2\" ht=\"26\" customHeight=\"1\">")
                .append("<c r=\"A2\" s=\"2\" t=\"inlineStr\"><is><t>").append(esc(colName)).append("</t></is></c>")
                .append("<c r=\"B2\" s=\"2\" t=\"inlineStr\"><is><t>单价(元)</t></is></c>")
                .append("<c r=\"C2\" s=\"2\" t=\"inlineStr\"><is><t>数量</t></is></c>")
                .append("<c r=\"D2\" s=\"2\" t=\"inlineStr\"><is><t>合计(元)</t></is></c>")
                .append("</row>");

        double sum = 0;
        for (int i = 0; i < items.size(); i++) {
            QuoteItem it = items.get(i);
            int r = i + 3;
            double amount = it.price * it.qty;
            sum += amount;

            b.append("<row r=\"").append(r).append("\" ht=\"24\" customHeight=\"1\">")
                    .append("<c r=\"A").append(r).append("\" s=\"3\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    .append(esc(it.name)).append("</t></is></c>")
                    .append("<c r=\"B").append(r).append("\" s=\"4\"><v>").append(num(it.price)).append("</v></c>")
                    .append("<c r=\"C").append(r).append("\" s=\"5\"><v>").append(num(it.qty)).append("</v></c>")
                    .append("<c r=\"D").append(r).append("\" s=\"4\"><v>").append(num(amount)).append("</v></c>")
                    .append("</row>");
        }

        int tr = items.size() + 3;
        b.append("<row r=\"").append(tr).append("\" ht=\"28\" customHeight=\"1\">")
                .append("<c r=\"A").append(tr).append("\" s=\"6\" t=\"inlineStr\"><is><t>总计</t></is></c>")
                .append("<c r=\"B").append(tr).append("\" s=\"6\"/>")
                .append("<c r=\"C").append(tr).append("\" s=\"6\"/>")
                .append("<c r=\"D").append(tr).append("\" s=\"7\"><v>").append(num(sum)).append("</v></c>")
                .append("</row>");

        b.append("</sheetData>");
        b.append("<mergeCells count=\"1\"><mergeCell ref=\"A1:D1\"/></mergeCells>");
        b.append("<pageMargins left=\"0.5\" right=\"0.5\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/>");
        b.append("</worksheet>");
        return b.toString();
    }

    private static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.format(Locale.US, "%.2f", v);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static final String STYLES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"#,##0.00\"/></numFmts>"
                    + "<fonts count=\"3\">"
                    + "<font><sz val=\"11\"/><color rgb=\"FF1B1B1F\"/><name val=\"宋体\"/><charset val=\"134\"/></font>"
                    + "<font><b/><sz val=\"11\"/><color rgb=\"FF1B1B1F\"/><name val=\"宋体\"/><charset val=\"134\"/></font>"
                    + "<font><b/><sz val=\"18\"/><color rgb=\"FF1B1B1F\"/><name val=\"宋体\"/><charset val=\"134\"/></font>"
                    + "</fonts>"
                    + "<fills count=\"3\">"
                    + "<fill><patternFill patternType=\"none\"/></fill>"
                    + "<fill><patternFill patternType=\"gray125\"/></fill>"
                    + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFEAF0FA\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                    + "</fills>"
                    + "<borders count=\"2\">"
                    + "<border><left/><right/><top/><bottom/><diagonal/></border>"
                    + "<border><left style=\"thin\"><color rgb=\"FFB7B7B7\"/></left>"
                    + "<right style=\"thin\"><color rgb=\"FFB7B7B7\"/></right>"
                    + "<top style=\"thin\"><color rgb=\"FFB7B7B7\"/></top>"
                    + "<bottom style=\"thin\"><color rgb=\"FFB7B7B7\"/></bottom><diagonal/></border>"
                    + "</borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"8\">"
                    + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"164\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                    + "</cellXfs>"
                    + "<cellStyles count=\"1\"><cellStyle name=\"常规\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                    + "</styleSheet>";
}
