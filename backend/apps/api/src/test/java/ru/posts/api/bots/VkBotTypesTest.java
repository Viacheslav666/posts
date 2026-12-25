package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class VkBotTypesTest {

    @Test
    void combinableAndWallBotsDoNotOccupyPrimarySlot() {
        assertThat(VkBotTypes.isCombinable(VkBotTypes.WIKIPEDIA)).isTrue();
        assertThat(VkBotTypes.isCombinable(VkBotTypes.WEATHER)).isTrue();
        assertThat(VkBotTypes.isCombinable(VkBotTypes.FACT)).isTrue();
        assertThat(VkBotTypes.isCombinable(VkBotTypes.MEME)).isTrue();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.CHATBOT)).isTrue();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.ANON_CHAT)).isTrue();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.AI_ASSISTANT)).isTrue();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.VOICE)).isTrue();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.FIRST_COMMENT)).isFalse();
        assertThat(VkBotTypes.isPrimaryMessageBot(VkBotTypes.WIKIPEDIA)).isFalse();
    }

    @Test
    void communityMayEnableOnlyOnePrimaryMessageBot() {
        List<String> enabled = List.of(VkBotTypes.CHATBOT, VkBotTypes.WIKIPEDIA, VkBotTypes.FIRST_COMMENT);
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.ANON_CHAT, enabled))
                .isTrue();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.AI_ASSISTANT, enabled))
                .isTrue();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.VOICE, enabled))
                .isTrue();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.CHATBOT, enabled))
                .isFalse();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.WEATHER, enabled))
                .isFalse();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.COMMENTATOR, enabled))
                .isFalse();
        assertThat(VkBotTypes.conflictsWithEnabledPrimary(VkBotTypes.VK_STORIES, enabled))
                .isFalse();
    }
}
