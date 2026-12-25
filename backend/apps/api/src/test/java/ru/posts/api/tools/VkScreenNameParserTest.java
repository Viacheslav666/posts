package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkScreenNameParserTest {

    @Test
    void parsesLinksMentionsAndIds() {
        assertThat(VkScreenNameParser.parse("https://vk.com/durov").screenName())
                .isEqualTo("durov");
        assertThat(VkScreenNameParser.parse("@durov").screenName()).isEqualTo("durov");
        assertThat(VkScreenNameParser.parse("club123").numericId()).isEqualTo(-123L);
        assertThat(VkScreenNameParser.parse("id456").numericId()).isEqualTo(456L);
        assertThat(VkScreenNameParser.parse("-789").groupHint()).isTrue();
        assertThat(VkScreenNameParser.parse("vk.com/wall-12_34").numericId()).isEqualTo(-12L);
    }
}
