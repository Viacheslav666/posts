package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkChannelScopesTest {

    @Test
    void parsesPublishingMediaScopesSeparatedBySpaces() {
        assertThat(VkChannelScopes.resolve("groups wall photos video docs", true))
                .isEqualTo("groups wall photos video docs");
        assertThat(VkChannelScopes.parse("groups wall photos video docs"))
                .containsExactly("groups", "wall", "photos", "video", "docs");
    }

    @Test
    void dropsRightsPublishingDoesNotNeed() {
        assertThat(VkChannelScopes.resolve("groups wall friends phone status market offline photos", true))
                .isEqualTo("groups wall photos");
        assertThat(VkChannelScopes.resolve("groups wall offline", false)).isEqualTo("groups wall offline");
    }

    @Test
    void blankUsesPublishingMediaDefaults() {
        for (String value : new String[] {null, "", "  ", ",", "friends"}) {
            assertThat(VkChannelScopes.resolve(value, true)).isEqualTo("groups wall photos video docs");
            assertThat(VkChannelScopes.resolve(value, false)).isEqualTo("groups wall photos video docs offline");
        }
    }

    @Test
    void configuredScopesOverrideDefaults() {
        assertThat(VkChannelScopes.resolve("groups wall", true)).isEqualTo("groups wall");
        assertThat(VkChannelScopes.resolve("groups,wall,offline", false)).isEqualTo("groups wall offline");
    }
}
