package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkChannelConnectPropertiesTest {

    @Test
    void vkIdModeMatchesChannelProperties() {
        VkChannelConnectProperties real = new VkChannelConnectProperties();
        real.setVkTokenUri("https://id.vk.ru/oauth2/auth");
        real.setVkAuthorizationUri("https://id.vk.ru/authorize");
        assertThat(real.vkIdMode()).isTrue();

        VkChannelConnectProperties oauthPath = new VkChannelConnectProperties();
        oauthPath.setVkTokenUri("http://127.0.0.1:8090/oauth2/auth");
        oauthPath.setVkAuthorizationUri("http://127.0.0.1:8090/oauth/vk/authorize");
        assertThat(oauthPath.vkIdMode()).isTrue();

        VkChannelConnectProperties emulator = new VkChannelConnectProperties();
        emulator.setSocialBaseUrl("http://127.0.0.1:8090");
        assertThat(emulator.vkIdMode()).isFalse();
    }

    @Test
    void vkScopesUsePublishingMediaDefaults() {
        VkChannelConnectProperties id = new VkChannelConnectProperties();
        id.setVkTokenUri("https://id.vk.ru/oauth2/auth");
        id.setVkAuthorizationUri("https://id.vk.ru/authorize");
        assertThat(id.vkScopes()).isEqualTo("groups wall photos video docs");

        VkChannelConnectProperties emulator = new VkChannelConnectProperties();
        emulator.setSocialBaseUrl("http://127.0.0.1:8090");
        assertThat(emulator.vkScopes()).isEqualTo("groups wall photos video docs offline");

        id.setVkScopes("  groups wall  ");
        assertThat(id.vkScopes()).isEqualTo("groups wall");
        assertThat(id.vkScopes()).doesNotContain("photos");
        assertThat(id.vkScopes()).doesNotContain("video");
        assertThat(id.vkScopes()).doesNotContain("docs");
    }

    @Test
    void publishingMediaScopesAreKeptAndRefreshStrategyDefaultsToLegacy() {
        VkChannelConnectProperties id = new VkChannelConnectProperties();
        id.setVkTokenUri("https://id.vk.ru/oauth2/auth");
        id.setVkAuthorizationUri("https://id.vk.ru/authorize");
        id.setVkScopes("groups wall photos video docs");
        assertThat(id.vkScopes()).isEqualTo("groups wall photos video docs");
        assertThat(id.refreshStrategy()).isEqualTo(ru.posts.security.oauth.VkRefreshStrategy.LEGACY);

        id.setVkScopes("groups wall friends phone status market offline");
        assertThat(id.vkScopes()).isEqualTo("groups wall");
        id.setVkRefreshStrategy("SDK_COMPATIBLE");
        assertThat(id.refreshStrategy()).isEqualTo(ru.posts.security.oauth.VkRefreshStrategy.SDK_COMPATIBLE);
    }
}
