package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VkBotDispatcherMatchTest {

    @Test
    void commentatorMatchesFirstKeywordRule() {
        Map<String, Object> config = Map.of(
                "rules",
                List.of(
                        Map.of("keyword", "цена", "reply", "Прайс в закрепе"),
                        Map.of("keyword", "доставка", "reply", "Доставка по городу")));
        assertThat(VkBotDispatcher.matchRule(config, "Какая цена?")).isEqualTo("Прайс в закрепе");
        assertThat(VkBotDispatcher.matchRule(config, "просто вопрос")).isNull();
    }

    @Test
    void chatbotMatchesCommandAndBuildsKeyboard() {
        Map<String, Object> config = Map.of(
                "commands",
                List.of(Map.of("command", "привет", "reply", "Здравствуйте")),
                "buttons",
                List.of("Помощь"));
        assertThat(VkBotDispatcher.matchCommand(config, "привет")).isEqualTo("Здравствуйте");
        assertThat(VkBotDispatcher.keyboardJson(config)).contains("Помощь");
    }
}
