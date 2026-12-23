package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkConnectionLabelsTest {

    @Test
    void connectionStatesHavePlainRussianLabelsWithoutEmDash() {
        assertThat(VkConnectionLabels.connectionStateLabel("ACTIVE")).isEqualTo("активно");
        assertThat(VkConnectionLabels.connectionStateLabel("SCOPES_UNCONFIRMED"))
                .isEqualTo("неподтверждённые права");
        assertThat(VkConnectionLabels.connectionStateLabel("PARTIAL_PERMISSIONS"))
                .isEqualTo("частичные права");
        assertThat(VkConnectionLabels.connectionStateLabel("MISSING_REQUIRED_SCOPES"))
                .isEqualTo("требуется восстановление разрешений");
        assertThat(VkConnectionLabels.connectionStateLabel("REAUTH_REQUIRED")).isEqualTo("требуется переподключение");
        assertThat(VkConnectionLabels.connectionStateLabel("TEMPORARILY_BLOCKED"))
                .isEqualTo("временно приостановлено");
        assertThat(VkConnectionLabels.connectionStateLabel("ACTIVE")).doesNotContain("—");
    }

    @Test
    void permissionStatusesMatchTheDiagnosticsTable() {
        assertThat(VkConnectionLabels.permissionStatus(true, true, false, true)).isEqualTo("granted");
        assertThat(VkConnectionLabels.permissionStatus(false, true, true, true)).isEqualTo("lost_after_refresh");
        assertThat(VkConnectionLabels.permissionStatus(false, true, false, false))
                .isEqualTo("not_requested");
        assertThat(VkConnectionLabels.permissionStatus(true, false, false, true))
                .isEqualTo("unconfirmed");
        assertThat(VkConnectionLabels.permissionStatusLabel("lost_after_refresh"))
                .isEqualTo("потеряно после обновления");
    }

    @Test
    void errorExplanationHidesTokensAndStackTraces() {
        String explanation = VkConnectionLabels.errorExplanation(
                "REAUTH_REQUIRED", "invalid_grant", "refresh_token=vk2.a.secret\n\tat ru.posts.Foo.bar");
        assertThat(explanation).contains("Переподключите ВКонтакте");
        assertThat(explanation).doesNotContain("vk2.");
        assertThat(explanation).doesNotContain("refresh_token");
        assertThat(explanation).doesNotContain("—");
        assertThat(VkConnectionLabels.sanitize("java.lang.RuntimeException: boom"))
                .doesNotContain("RuntimeException");
    }
}
