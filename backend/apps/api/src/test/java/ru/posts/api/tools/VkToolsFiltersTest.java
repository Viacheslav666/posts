package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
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

    @Test
    void wallFiltersMatchAttachmentTypesAndSkipWhenNoneSelected() throws Exception {
        var photoPost = mapper.readTree(
                """
                {"id":1,"date":1700000000,"text":"фото","attachments":[{"type":"photo"}]}
                """);
        var videoPost = mapper.readTree(
                """
                {"id":2,"date":1700000000,"text":"клип","attachments":[{"type":"video","video":{"type":"short_video"}}]}
                """);
        var emptyPost = mapper.readTree("{\"id\":3,\"date\":1700000000,\"text\":\"текст\"}");
        assertThat(VkToolsFilters.matchesWall(photoPost, Map.of())).isTrue();
        assertThat(VkToolsFilters.matchesWall(photoPost, Map.of("attachmentTypes", List.of("photo"))))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(photoPost, Map.of("attachmentTypes", List.of("video"))))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(videoPost, Map.of("attachmentTypes", List.of("video"))))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(emptyPost, Map.of("attachmentTypes", List.of("none"))))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(photoPost, Map.of("attachmentTypes", List.of("none"))))
                .isFalse();
        var wiki = mapper.readTree(
                """
                {"id":4,"date":1700000000,"attachments":[{"type":"page"},{"type":"article"},{"type":"audio_playlist"}]}
                """);
        assertThat(VkToolsFilters.matchesWall(wiki, Map.of("attachmentTypes", List.of("wiki", "article", "playlist"))))
                .isTrue();
    }

    @Test
    void wallFiltersMatchMetricsAndViewRatios() throws Exception {
        var post = mapper.readTree(
                """
                {"id":1,"date":1700000000,"likes":{"count":20},"comments":{"count":4},"reposts":{"count":2},"views":{"count":100}}
                """);
        assertThat(VkToolsFilters.matchesWall(post, Map.of("likesFrom", 10, "likesTo", 30)))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("likesFrom", 21))).isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("commentsTo", 3))).isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("viewsFrom", 100, "viewsTo", 100)))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("repostsFrom", 2, "repostsTo", 2)))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("likesViewsFrom", 20, "likesViewsTo", 20)))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("commentsViewsFrom", 5)))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("repostsViewsTo", 1)))
                .isFalse();
    }

    @Test
    void wallFiltersUseAllowAndDenyWordsIncludingRepostText() throws Exception {
        var post = mapper.readTree(
                """
                {"id":1,"owner_id":-10,"from_id":-10,"date":1700000000,"text":"акция сегодня","copy_history":[{"text":"старый архив"}]}
                """);
        assertThat(VkToolsFilters.matchesWall(post, Map.of("allowWords", List.of("акция"))))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("allowWords", List.of("скидка"))))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("denyWords", List.of("акция"))))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("allowWords", List.of("архив"))))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("allowWords", List.of("архив"), "checkRepostText", true)))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(post, Map.of("denyWords", List.of("архив"), "checkRepostText", true)))
                .isFalse();
    }

    @Test
    void wallFiltersRespectAuthorAndInclusiveDates() throws Exception {
        var ownerPost = mapper.readTree(
                """
                {"id":1,"owner_id":-10,"from_id":-10,"date":1700000000,"text":"от сообщества"}
                """);
        var userPost = mapper.readTree(
                """
                {"id":2,"owner_id":-10,"from_id":55,"date":1700000000,"text":"от пользователя"}
                """);
        assertThat(VkToolsFilters.matchesWall(ownerPost, Map.of("authorFilter", "owner")))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(userPost, Map.of("authorFilter", "owner")))
                .isFalse();
        assertThat(VkToolsFilters.matchesWall(userPost, Map.of("authorFilter", "users")))
                .isTrue();
        assertThat(VkToolsFilters.matchesWall(
                        ownerPost, Map.of("from", "2023-11-14T22:13:20Z", "to", "2023-11-14T22:13:20Z")))
                .isTrue();
        assertThat(VkToolsFilters.wallApiFilter("users")).isEqualTo("others");
        assertThat(VkToolsFilters.wallApiFilter("owner")).isEqualTo("owner");
        assertThat(VkToolsFilters.wallApiFilter("all")).isEqualTo("all");
    }
}
