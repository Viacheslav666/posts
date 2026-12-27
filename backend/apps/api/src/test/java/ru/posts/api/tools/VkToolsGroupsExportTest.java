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
        }
        return response;
    }
}
