package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.api.web.dto.tools.VkToolsDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkToolJobRepository;

@ExtendWith(MockitoExtension.class)
class VkToolsGroupsExportTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock
    WorkspaceAccessService access;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    VkToolJobRepository jobRepository;

    @Mock
    VkToolsTokenResolver tokens;

    @Mock
    VkToolsVkClient vk;

    private VkToolsServiceImpl service;
    private UUID workspaceId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        workspaceId = UUID.fromString("019a0000-0000-7000-8000-000000000001");
        userId = UUID.fromString("019a0000-0000-7000-8000-000000000002");
        service = new VkToolsServiceImpl(
                access, channelRepository, jobRepository, tokens, vk, new VkToolsProperties(), millis -> {});
        when(channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(List.of());
        when(tokens.requireWorkspaceToken(workspaceId))
                .thenReturn(new VkToolsTokenResolver.Token("user-token", "vk-user:9", UUID.randomUUID()));
    }

    @Test
    void exportGroupsKeepsPagingWhenFirstPageIsShortOfReportedCount() {
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenAnswer(invocation -> {
                    Map<String, String> params = invocation.getArgument(3);
                    int offset = Integer.parseInt(params.get("offset"));
                    if (offset == 0) {
                        return groupsPage(1678, 0, 997);
                    }
                    if (offset == 1000) {
                        return groupsPage(1678, 1000, 678);
                    }
                    return groupsPage(1678, offset, 0);
                });

        VkToolsDtos.GroupExport export = service.exportGroups(userId, workspaceId);

        assertThat(export.items()).hasSize(1675);
        assertThat(export.items().getFirst().id()).isEqualTo("-1");
        assertThat(export.items().get(996).id()).isEqualTo("-997");
        assertThat(export.items().get(997).id()).isEqualTo("-1001");
        assertThat(export.items().getLast().id()).isEqualTo("-1678");
    }

    @Test
    void exportGroupsPagesBeyondFiveThousandGroups() {
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenAnswer(invocation -> {
                    Map<String, String> params = invocation.getArgument(3);
                    int offset = Integer.parseInt(params.get("offset"));
                    int remaining = Math.max(0, 5500 - offset);
                    int size = Math.min(1000, remaining);
                    return groupsPage(5500, offset, size);
                });

        VkToolsDtos.GroupExport export = service.exportGroups(userId, workspaceId);

        assertThat(export.items()).hasSize(5500);
        assertThat(export.items().getLast().id()).isEqualTo("-5500");
    }

    @Test
    void exportGroupsRetriesVkRateLimitInsteadOfStoppingAtTheFirstPage() {
        AtomicInteger secondPageAttempts = new AtomicInteger();
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenAnswer(invocation -> {
                    Map<String, String> params = invocation.getArgument(3);
                    int offset = Integer.parseInt(params.get("offset"));
                    if (offset == 0) {
                        return groupsPage(1500, 0, 1000);
                    }
                    if (offset == 1000 && secondPageAttempts.getAndIncrement() == 0) {
                        throw new VkToolsVkException(9, "groups.get", "Flood control");
                    }
                    if (offset == 1000) {
                        return groupsPage(1500, 1000, 500);
                    }
                    return groupsPage(1500, offset, 0);
                });

        VkToolsDtos.GroupExport export = service.exportGroups(userId, workspaceId);

        assertThat(export.items()).hasSize(1500);
        assertThat(secondPageAttempts.get()).isEqualTo(2);
    }

    private static JsonNode groupsPage(int total, int offset, int size) {
        ObjectNode response = MAPPER.createObjectNode();
        response.put("count", total);
        ArrayNode items = response.putArray("items");
        for (int i = 0; i < size; i++) {
            int id = offset + i + 1;
            ObjectNode group = items.addObject();
            group.put("id", id);
            group.put("name", "G" + id);
            group.put("screen_name", "g" + id);
            group.put("members_count", id * 10);
        }
        return response;
    }

    @Test
    void exportGroupsMapsMembersCountFromGroupsGet() {
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenReturn(groupsPage(2, 0, 2));

        VkToolsDtos.GroupExport export = service.exportGroups(userId, workspaceId);

        assertThat(export.items()).hasSize(2);
        assertThat(export.items().getFirst().membersCount()).isEqualTo(10);
        assertThat(export.items().get(1).membersCount()).isEqualTo(20);
        assertThat(export.items().getFirst().url()).isEqualTo("https://vk.com/g1");
    }

    @Test
    void exportGroupsFillsMembersCountViaGetByIdWhenGroupsGetOmitsIt() {
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenAnswer(invocation -> {
                    ObjectNode response = MAPPER.createObjectNode();
                    response.put("count", 1);
                    ArrayNode items = response.putArray("items");
                    ObjectNode group = items.addObject();
                    group.put("id", 42);
                    group.put("name", "Club");
                    group.put("screen_name", "club42");
                    return response;
                });
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.getById"), any()))
                .thenAnswer(invocation -> {
                    Map<String, String> params = invocation.getArgument(3);
                    assertThat(params.get("group_ids")).isEqualTo("42");
                    assertThat(params.get("fields")).contains("members_count");
                    ArrayNode groups = MAPPER.createArrayNode();
                    ObjectNode group = groups.addObject();
                    group.put("id", 42);
                    group.put("name", "Club");
                    group.put("screen_name", "club42");
                    group.put("members_count", 1500);
                    return groups;
                });

        VkToolsDtos.GroupExport export = service.exportGroups(userId, workspaceId);

        assertThat(export.items()).hasSize(1);
        assertThat(export.items().getFirst().membersCount()).isEqualTo(1500);
    }

    @Test
    void exportGroupsFileWritesCsvBomAndXlsxNumericMembers() {
        when(vk.call(eq("user-token"), eq("vk-user:9"), eq("groups.get"), any()))
                .thenReturn(groupsPage(1, 0, 1));

        VkToolsDtos.GroupExportFile csv = service.exportGroupsFile(userId, workspaceId, "csv");
        String csvText = new String(csv.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv.filename()).isEqualTo("vk-groups.csv");
        assertThat(csvText.charAt(0)).isEqualTo('\ufeff');
        assertThat(csvText).contains("ID группы;Наименование группы;Ссылка на группу;Количество подписчиков");
        assertThat(csvText).contains("-1;G1;https://vk.com/g1;10");

        VkToolsDtos.GroupExportFile xlsx = service.exportGroupsFile(userId, workspaceId, "xlsx");
        assertThat(xlsx.filename()).isEqualTo("vk-groups.xlsx");
        String sheet = unzipSheet(xlsx.body());
        assertThat(sheet).contains("Количество подписчиков");
        assertThat(sheet).contains("<c t=\"n\"><v>10</v></c>");
        assertThat(sheet).contains("customWidth=\"1\"");
    }

    private static String unzipSheet(byte[] xlsx) {
        try (java.util.zip.ZipInputStream zip =
                new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsx))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("xl/worksheets/sheet1.xml".equals(entry.getName())) {
                    return new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
        throw new AssertionError("sheet1.xml missing");
    }
}
