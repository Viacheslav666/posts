package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkBotCommandsTest {

    @Test
    void parsesWikipediaWeatherAndFactCommands() {
        assertThat(VkBotCommands.wikiQuery("/wiki Байкал")).contains("Байкал");
        assertThat(VkBotCommands.wikiQuery("/wiki")).contains("");
        assertThat(VkBotCommands.weatherCity("/weather Казань")).contains("Казань");
        assertThat(VkBotCommands.weatherCity("Погода")).contains("");
        assertThat(VkBotCommands.isFact("/fact")).isTrue();
        assertThat(VkBotCommands.isFact("Факт")).isTrue();
        assertThat(VkBotCommands.isMeme("Хочу мем")).isTrue();
        assertThat(VkBotFacts.FACTS).isNotEmpty();
        assertThat(VkBotFacts.factAt(0)).isEqualTo(VkBotFacts.FACTS.get(0));
    }

    @Test
    void parsesAnonChatControls() {
        assertThat(VkBotCommands.isAnonStart("Начать")).isTrue();
        assertThat(VkBotCommands.isAnonStopKeyboard("!кнопкистоп")).isTrue();
        assertThat(VkBotCommands.genderChoice("Я девушка")).contains("female");
        assertThat(VkBotCommands.preferredGenderChoice("Любой пол")).contains("any");
    }
}
