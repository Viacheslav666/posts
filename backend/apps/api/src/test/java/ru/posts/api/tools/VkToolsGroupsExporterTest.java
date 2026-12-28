package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.api.web.dto.tools.VkToolsDtos;

class VkToolsGroupsExporterTest {

    @Test
    void csvUsesBomSemicolonAndIntegerMembers() {
        byte[] csv = VkToolsGroupsExporter.toCsv(List.of(sample()));
        String text = new String(csv, StandardCharsets.UTF_8);
        assertThat(text.charAt(0)).isEqualTo('\ufeff');
        assertThat(text)
                .contains("ID группы;Наименование группы;Ссылка на группу;Количество подписчиков")
                .contains("-77;Клуб;https://vk.com/club77;321");
    }

    @Test
    void xlsxUsesNumericMembersAndColumnWidths() {
        String sheet = sheetXml(VkToolsGroupsExporter.toXlsx(List.of(sample())));
        assertThat(sheet).contains("width=\"40\"");
        assertThat(sheet).contains("<c t=\"n\"><v>321</v></c>");
        assertThat(sheet).contains("https://vk.com/club77");
    }

    private static VkToolsDtos.GroupExportItem sample() {
        return new VkToolsDtos.GroupExportItem("-77", "Клуб", null, "https://vk.com/club77", "admin", 321);
    }

    private static String sheetXml(byte[] xlsx) {
        try (java.util.zip.ZipInputStream zip =
                new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsx))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("xl/worksheets/sheet1.xml".equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
        throw new AssertionError("sheet1.xml missing");
    }
}
