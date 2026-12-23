package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.posts.api.web.dto.channel.ChannelDtos;

class ChannelDiagnosticsBuilderTest {

    @Test
    void unconfirmedStoredScopeIsNotAGrantAndNotARevocation() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "active",
                Set.of("wall", "groups"),
                null,
                null,
                false,
                false,
                null,
                false,
                null,
                null,
                false,
                Set.of("wall", "groups", "photos"));

        ChannelDtos.ChannelPermissionCheck wall = permission(diagnostics, "wall");
        assertThat(wall.granted()).isTrue();
        assertThat(wall.note()).contains("Последнее известное право. Для текущего токена не подтверждено.");
        ChannelDtos.ChannelPermissionCheck photos = permission(diagnostics, "photos");
        assertThat(photos.granted()).isFalse();
        assertThat(photos.note()).contains("Нужно для фото.");
        assertThat(photos.note()).doesNotContain("Сейчас не запрашивается при подключении.");
        assertThat(photos.note()).contains("Запрошено при подключении. Провайдер его не вернул.");
        assertThat(diagnostics.verifiedSummary()).contains("Права текущего токена не подтверждены.");
        assertThat(diagnostics.reauthRecommended()).isFalse();
    }

    @Test
    void confirmedScopeDoesNotProveTheMethodIsAllowed() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "active",
                Set.of("wall"),
                null,
                null,
                true,
                true,
                null,
                false,
                null,
                null,
                true,
                Set.of("wall", "groups"));

        assertThat(permission(diagnostics, "wall").note())
                .contains("Провайдер вернул это право. Сохранённое право не доказывает, что метод разрешён.");
        assertThat(permission(diagnostics, "groups").note())
                .contains("Запрошено при подключении. Провайдер его не вернул.");
        assertThat(diagnostics.verifiedSummary()).doesNotContain("Права текущего токена не подтверждены.");
        assertThat(diagnostics.verifiedSummary()).doesNotContain("Право wall не выдано");
        assertThat(permission(diagnostics, "wall").status()).isEqualTo("granted");
        assertThat(permission(diagnostics, "wall").statusLabel()).isEqualTo("выдано");
    }

    @Test
    void lostScopeAfterRefreshIsNamedInThePermissionTable() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "no_permissions",
                Set.of("groups"),
                null,
                "wall lost",
                false,
                false,
                null,
                false,
                null,
                null,
                true,
                Set.of("wall", "groups", "photos"),
                Set.of("wall"));

        assertThat(permission(diagnostics, "wall").status()).isEqualTo("lost_after_refresh");
        assertThat(permission(diagnostics, "wall").statusLabel()).isEqualTo("потеряно после обновления");
        assertThat(permission(diagnostics, "photos").status()).isEqualTo("missing");
        assertThat(permission(diagnostics, "video").status()).isEqualTo("not_requested");
        assertThat(permission(diagnostics, "video").statusLabel()).isEqualTo("не запрашивалось");
        assertThat(diagnostics.lastError()).doesNotContain("vk2.");
        assertThat(diagnostics.errorExplanation()).doesNotContain("—");
    }

    @Test
    void technicalLastErrorIsReplacedWithASafeExplanation() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "active",
                Set.of("wall"),
                null,
                "java.lang.IllegalStateException: access_token=vk2.a.secret",
                false,
                false,
                null,
                false,
                null,
                null,
                true,
                Set.of("wall"));

        assertThat(diagnostics.lastError()).doesNotContain("vk2.a.secret");
        assertThat(diagnostics.lastError()).doesNotContain("IllegalStateException");
        assertThat(diagnostics.lastError()).doesNotContain("access_token");
    }

    @Test
    void missingWallScopeIsNamedWithoutRewritingTheProbeSummary() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "no_permissions",
                Set.of("groups"),
                null,
                null,
                true,
                true,
                null,
                false,
                null,
                null,
                false,
                Set.of("groups", "wall"));

        assertThat(diagnostics.verifiedSummary()).contains("Вызван groups.getById");
        assertThat(diagnostics.verifiedSummary()).contains("Права текущего токена не подтверждены.");
        assertThat(diagnostics.verifiedSummary()).contains("Право wall не выдано: публикация на стену недоступна.");
        assertThat(diagnostics.verifiedSummary()).doesNotContain("—");
        assertThat(diagnostics.reauthRecommended()).isFalse();
    }

    @Test
    void error15DoesNotRecommendReauth() {
        ChannelDtos.ChannelDiagnostics diagnostics = ChannelDiagnosticsBuilder.build(
                "active", Set.of("wall"), null, null, true, false, 15, false, null, null, true, Set.of("wall"));

        assertThat(diagnostics.reauthRecommended()).isFalse();
        assertThat(diagnostics.verifiedSummary()).contains("код 15");
        assertThat(diagnostics.verifiedSummary()).contains("не переведён в статус переподключения");
    }

    private static ChannelDtos.ChannelPermissionCheck permission(
            ChannelDtos.ChannelDiagnostics diagnostics, String scope) {
        return diagnostics.permissions().stream()
                .filter(row -> scope.equals(row.scope()))
                .findFirst()
                .orElseThrow();
    }
}
