package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkBotKeywordMatcherTest {

    @Test
    void matchesKeywordIgnoringCaseAndYo() {
        assertThat(VkBotKeywordMatcher.containsKeyword("Подскажите ЦЕНУ доставки", "цену"))
                .isTrue();
        assertThat(VkBotKeywordMatcher.containsKeyword("Все ещё актуально", "еще"))
                .isTrue();
        assertThat(VkBotKeywordMatcher.containsKeyword("привет", "пока")).isFalse();
    }

    @Test
    void matchesChatbotCommandWithSlashAndRemainder() {
        assertThat(VkBotKeywordMatcher.equalsCommand("/help сейчас", "help")).isTrue();
        assertThat(VkBotKeywordMatcher.equalsCommand("Привет", "привет")).isTrue();
        assertThat(VkBotKeywordMatcher.remainderAfterCommand("/wiki Байкал", "wiki"))
                .isEqualTo("Байкал");
    }
}
