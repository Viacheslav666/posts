package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.social.vk.VkWallPostGate;

class PublicationFailedEventTest {

    @Test
    void payloadIncludesReasonAndPostLinkFields() throws Exception {
        UUID workspaceId = UUID.randomUUID();
        UUID postId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        UUID publicationId = UUID.randomUUID();
        String json = PublicationFailedEvent.payload(
                new ObjectMapper(),
                "vk",
                "no_permissions",
                workspaceId,
                postId,
                channelId,
                publicationId,
                VkWallPostGate.BLOCK_MESSAGE);

        var node = new ObjectMapper().readTree(json);
        assertThat(node.path("network").asText()).isEqualTo("vk");
        assertThat(node.path("result").asText()).isEqualTo("no_permissions");
        assertThat(node.path("workspaceId").asText()).isEqualTo(workspaceId.toString());
        assertThat(node.path("postId").asText()).isEqualTo(postId.toString());
        assertThat(node.path("channelId").asText()).isEqualTo(channelId.toString());
        assertThat(node.path("publicationId").asText()).isEqualTo(publicationId.toString());
        assertThat(node.path("errorCode").asText()).isEqualTo("no_permissions");
        assertThat(node.path("errorMessage").asText()).isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
        assertThat(node.path("errorMessage").asText()).doesNotContain("—");
    }

    @Test
    void russianMessageForVkProfileDenial() {
        assertThat(PublicationFailedEvent.russianMessage("vk", "no_permissions", "Method is not available"))
                .isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
        assertThat(PublicationFailedEvent.russianMessage("vk", "no_permissions", VkWallPostGate.COMMUNITY_WALL_MESSAGE))
                .isEqualTo(VkWallPostGate.COMMUNITY_WALL_MESSAGE)
                .doesNotContain("личную страницу")
                .doesNotContain("—");
        assertThat(PublicationFailedEvent.russianMessage("vk", "auth", "User authorization failed"))
                .isEqualTo("Канал нужно переподключить: доступ отклонён.");
        assertThat(PublicationFailedEvent.russianMessage("tg", "attempts_exhausted", "timeout"))
                .isEqualTo("Не удалось опубликовать после нескольких попыток.");
        String photos = PublicationFailedEvent.russianMessage("vk", "missing_scope:photos", "current scopes");
        assertThat(photos).contains("photos").doesNotContain("—");
        assertThat(PublicationFailedEvent.recommendation("missing_scope:photos"))
                .isNotBlank();
        assertThat(PublicationFailedEvent.russianMessage("vk", "vk_denied:wall.post:15", "Access denied"))
                .doesNotContain("—")
                .doesNotContain("переподключите");
    }

    @Test
    void wallScopeDenialCopyIsSharedByApiHistoryAndNotification() throws Exception {
        String code = "token_scope_denied:wall";
        String message = PublicationFailedEvent.russianMessage("vk", code, "vk2.a.SECRETTOKEN");
        String recommendation = PublicationFailedEvent.recommendation(code);
        String json = PublicationFailedEvent.payload(
                new ObjectMapper(),
                "vk",
                code,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                message);

        assertThat(message).isEqualTo(PublicationFailedEvent.WALL_SCOPE_DENIED);
        assertThat(message).doesNotContain("—").doesNotContain("SECRETTOKEN");
        assertThat(message).doesNotContain("Исправьте содержимое");
        assertThat(recommendation).doesNotContain("уберите").doesNotContain("—");
        assertThat(recommendation).contains("Текст и вложения менять не нужно");
        var node = new ObjectMapper().readTree(json);
        assertThat(node.path("errorCode").asText()).isEqualTo(code);
        assertThat(node.path("errorMessage").asText()).isEqualTo(message);
        assertThat(node.path("recommendation").asText()).isEqualTo(recommendation);
        assertThat(PublicationFailedEvent.retainsDraft(code)).isTrue();
    }

    @Test
    void generic15DoesNotAskToReconnectTheChannel() {
        String message = PublicationFailedEvent.russianMessage("vk", "vk_unknown:wall.post:15", "Access denied");
        String recommendation = PublicationFailedEvent.recommendation("vk_unknown:wall.post:15");
        assertThat(message).doesNotContain("переподключите").doesNotContain("—");
        assertThat(recommendation).doesNotContain("переподключите").doesNotContain("Исправьте содержимое");
    }

    @Test
    void attachmentDenialKeepsMediaAndTokenFailuresStayDistinct() {
        assertThat(PublicationFailedEvent.russianMessage("vk", "missing_scope:photos", null))
                .contains("Вложение сохранено")
                .doesNotContain("—");
        assertThat(PublicationFailedEvent.recommendation("missing_scope:photos"))
                .contains("не удаляется");
        assertThat(PublicationFailedEvent.russianMessage("vk", "token_expired", null))
                .contains("истёк");
        assertThat(PublicationFailedEvent.russianMessage("vk", "token_revoked", null))
                .contains("отозван");
        assertThat(PublicationFailedEvent.russianMessage("vk", "community_access", null))
                .contains("сообществу");
        assertThat(PublicationFailedEvent.russianMessage("vk", "reconcile_inconclusive", null))
                .contains("Черновик сохранён")
                .doesNotContain("—");
        assertThat(PublicationFailedEvent.retainsDraft("reconcile_inconclusive"))
                .isTrue();
        assertThat(PublicationFailedEvent.retainsDraft("auth")).isFalse();
    }
}
