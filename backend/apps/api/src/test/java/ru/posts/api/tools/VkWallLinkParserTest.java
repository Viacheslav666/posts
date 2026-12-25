package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VkWallLinkParserTest {

    @Test
    void parsesVkComAndVkRuWallLinks() {
        assertThat(VkWallLinkParser.parseOne("https://vk.com/wall-71030095_12"))
                .isEqualTo(new VkWallLinkParser.WallPostRef(-71030095L, 12L));
        assertThat(VkWallLinkParser.parseOne("https://vk.ru/wall123_9?w=wall123_9"))
                .isEqualTo(new VkWallLinkParser.WallPostRef(123L, 9L));
        assertThat(VkWallLinkParser.parseOne("wall-1_2")).isEqualTo(new VkWallLinkParser.WallPostRef(-1L, 2L));
        assertThat(VkWallLinkParser.parseOne("https://example.com/post")).isNull();
    }

    @Test
    void parseAllKeepsUniquePostsFromMultilineInput() {
        var refs = VkWallLinkParser.parseAll(
                """
                https://vk.com/wall-10_1
                https://vk.ru/wall-10_1
                https://vk.com/wall-10_2
                not a link
                """);
        assertThat(refs)
                .containsExactly(
                        new VkWallLinkParser.WallPostRef(-10L, 1L), new VkWallLinkParser.WallPostRef(-10L, 2L));
    }
}
