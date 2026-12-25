package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VkToolsFiltersTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void wallFiltersKeepRepostsLinksAndKeywords() throws Exception {
        var post = mapper.readTree(
                """
                {"id":1,"date":1700000000,"text":"see https://example.com","copy_history":[{}]}
                """);
        assertThat(VkToolsFilters.matchesWall(
                        post, Map.of("onlyReposts", true, "onlyWithLinks", true, "keyword", "example")))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("keyword", "missing")))
                .isFalse();
        var plain = mapper.readTree("{\"id\":2,\"date\":1700000000,\"text\":\"hello\"}");
        assertThat(VkToolsFilters.matchesWall(plain, Map.of("onlyReposts", true)))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(plain, Map.of("onlyWithLinks", true)))
                .isFalse();
    }

    @Test
    void datedFiltersUseVideoAddingDateAndKeyword() throws Exception {
        var video = mapper.readTree(
                """
                {"id":9,"adding_date":1700000000,"title":"Новогодний ролик","description":"архив"}
                """);
        assertThat(VkToolsFilters.matchesDated(video, Map.of("keyword", "новогодний")))
                .isTrue();
        assertThat(VkToolsFilters.matchesDated(video, Map.of("from", "2024-01-01T00:00:00Z", "keyword", "новогодний")))
                .isFalse();
        assertThat(VkToolsFilters.matchesDated(video, Map.of("keyword", "missing")))
                .isFalse();
    }
}
