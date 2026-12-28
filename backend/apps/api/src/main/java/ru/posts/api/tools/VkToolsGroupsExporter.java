package ru.posts.api.tools;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import ru.posts.api.web.dto.tools.VkToolsDtos;

/** CSV / XLSX export for the VK groups list tool. */
public final class VkToolsGroupsExporter {

    public static final String CSV_CONTENT_TYPE = "text/csv; charset=utf-8";
    public static final String XLSX_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final String[] HEADERS = {
        "ID группы", "Наименование группы", "Ссылка на группу", "Количество подписчиков"
    };

    private VkToolsGroupsExporter() {}

    public static byte[] toCsv(List<VkToolsDtos.GroupExportItem> items) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            writer.write('\ufeff');
            writer.write(String.join(";", HEADERS));
            writer.write('\n');
            for (VkToolsDtos.GroupExportItem item : items) {
                writer.write(csv(item.id()));
                writer.write(';');
                writer.write(csv(item.name()));
                writer.write(';');
                writer.write(csv(item.url()));
                writer.write(';');
                writer.write(item.membersCount() == null ? "" : Integer.toString(item.membersCount()));
                writer.write('\n');
            }
        } catch (IOException ex) {
            throw new IllegalStateException("CSV export failed", ex);
        }
        return out.toByteArray();
    }

    public static byte[] toXlsx(List<VkToolsDtos.GroupExportItem> items) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                write(zip, "[Content_Types].xml", contentTypes());
                write(zip, "_rels/.rels", rootRels());
                write(zip, "xl/workbook.xml", workbook());
                write(zip, "xl/_rels/workbook.xml.rels", workbookRels());
                write(zip, "xl/worksheets/sheet1.xml", sheet(items));
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("XLSX export failed", ex);
        }
    }

    private static void write(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String contentTypes() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                </Types>
                """;
    }

    private static String rootRels() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
                """;
    }

    private static String workbook() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="Список групп" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
                """;
    }

    private static String workbookRels() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
                """;
    }

    private static String sheet(List<VkToolsDtos.GroupExportItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <cols>
                    <col min="1" max="1" width="16" customWidth="1"/>
                    <col min="2" max="2" width="40" customWidth="1"/>
                    <col min="3" max="3" width="42" customWidth="1"/>
                    <col min="4" max="4" width="26" customWidth="1"/>
                  </cols>
                  <sheetData>
                """);
        sb.append("<row>")
                .append(textCell(HEADERS[0]))
                .append(textCell(HEADERS[1]))
                .append(textCell(HEADERS[2]))
                .append(textCell(HEADERS[3]))
                .append("</row>");
        for (VkToolsDtos.GroupExportItem item : items) {
            sb.append("<row>")
                    .append(textCell(nullToEmpty(item.id())))
                    .append(textCell(nullToEmpty(item.name())))
                    .append(textCell(nullToEmpty(item.url())))
                    .append(numberCell(item.membersCount()))
                    .append("</row>");
        }
        sb.append("</sheetData></worksheet>");
        return sb.toString();
    }

    private static String textCell(String value) {
        return "<c t=\"inlineStr\"><is><t>" + xml(value) + "</t></is></c>";
    }

    private static String numberCell(Integer value) {
        if (value == null) {
            return textCell("");
        }
        return "<c t=\"n\"><v>" + value + "</v></c>";
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(";") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
