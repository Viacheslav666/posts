package ru.posts.api.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.api.channel.ChannelService;
import ru.posts.api.web.dto.channel.ChannelDtos;
import ru.posts.security.auth.PostsPrincipal;
import ru.posts.security.auth.SecurityAuthSupport;

@ExtendWith(MockitoExtension.class)
class ChannelControllerVkConnectionTest {

    @Mock
    private ChannelService channelService;

    @Mock
    private HttpServletRequest httpRequest;

    @InjectMocks
    private ChannelController controller;

    @Test
    void vkConnectionReturnsAccountSummaryFields() {
        UUID userId = UUID.fromString("019a0000-0002-7000-8000-000000000001");
        UUID workspaceId = UUID.fromString("019a0000-0002-7000-8000-000000000002");
        UUID accountId = UUID.fromString("019a0000-0002-7000-8000-000000000003");
        ChannelDtos.VkAccountConnection account = new ChannelDtos.VkAccountConnection(
                accountId,
                "Тестовый аккаунт",
                "PARTIAL_PERMISSIONS",
                "частичные права",
                Instant.parse("2026-12-23T10:00:00Z"),
                Instant.parse("2026-12-23T11:00:00Z"),
                4,
                2,
                1,
                true,
                false,
                true,
                false,
                "После обновления токена пропала часть прав.",
                null,
                List.of(new ChannelDtos.ChannelPermissionCheck(
                        "photos", false, false, "Нужно для фото.", "lost_after_refresh", "потеряно после обновления")));
        when(channelService.vkConnection(userId, workspaceId))
                .thenReturn(new ChannelDtos.VkConnectionDiagnostics(workspaceId, List.of(account)));

        try (MockedStatic<SecurityAuthSupport> mocked = Mockito.mockStatic(SecurityAuthSupport.class)) {
            mocked.when(SecurityAuthSupport::requirePrincipal).thenReturn(new PostsPrincipal(userId, null));
            ChannelDtos.VkConnectionDiagnostics diagnostics = controller.vkConnection(workspaceId);
            assertThat(diagnostics.accounts()).hasSize(1);
            ChannelDtos.VkAccountConnection row = diagnostics.accounts().getFirst();
            assertThat(row.connectionStateLabel()).isEqualTo("частичные права");
            assertThat(row.lastRefreshAt()).isEqualTo(Instant.parse("2026-12-23T10:00:00Z"));
            assertThat(row.tokenExpiresAt()).isEqualTo(Instant.parse("2026-12-23T11:00:00Z"));
            assertThat(row.linkedGroupCount()).isEqualTo(4);
            assertThat(row.waitingPermissionsCount()).isEqualTo(2);
            assertThat(row.permissions().getFirst().statusLabel()).isEqualTo("потеряно после обновления");
        }
    }

    @Test
    void resumePublicationsDelegatesConfirmationFlag() {
        UUID userId = UUID.fromString("019a0000-0002-7000-8000-000000000001");
        UUID workspaceId = UUID.fromString("019a0000-0002-7000-8000-000000000002");
        ChannelDtos.ResumeVkPublicationsResponse expected = new ChannelDtos.ResumeVkPublicationsResponse(
                3,
                1,
                false,
                "Публикации возобновлены. Просроченные задачи поставлены в очередь без повторного создания.",
                new ChannelDtos.VkConnectionDiagnostics(workspaceId, List.of()));
        when(httpRequest.getRemoteAddr()).thenReturn("127.0.0.1");
        when(channelService.resumeVkPublications(eq(userId), eq(workspaceId), any(), any()))
                .thenReturn(expected);

        try (MockedStatic<SecurityAuthSupport> mocked = Mockito.mockStatic(SecurityAuthSupport.class)) {
            mocked.when(SecurityAuthSupport::requirePrincipal).thenReturn(new PostsPrincipal(userId, null));
            ChannelDtos.ResumeVkPublicationsResponse response = controller.vkConnectionResume(
                    workspaceId, new ChannelDtos.ResumeVkPublicationsRequest(null, true), httpRequest);
            assertThat(response.resumedCount()).isEqualTo(3);
            assertThat(response.message()).doesNotContain("—");
            assertThat(response.message()).doesNotContain("vk2.");
        }
    }
}
