package ru.posts.grabber.transform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ru.posts.grabber.config.GrabberConfigSupport;

class ContentTransformerTest {

    @Test
    @DisplayName("strip hashtags, mentions, phones, links, all text")
    void stripTextTransforms() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of(
                        "strip_hashtags", true,
                        "strip_mentions", true,
                        "strip_phones", true,
                        "strip_all_links", true)));
        String text = ContentTransformer.transform(
                "Привет #новости @admin см https://example.com и +7 999 111-22-33", config);
        assertThat(text).doesNotContain("#новости").doesNotContain("@admin");
        assertThat(text).doesNotContain("example.com").doesNotContain("999");
        assertThat(text).contains("Привет");

        Map<String, Object> wipe =
                GrabberConfigSupport.withDefaults(Map.of("transform", Map.of("strip_all_text", true)));
        assertThat(ContentTransformer.transform("любой текст", wipe)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "strip_photo,photo",
        "strip_video,video",
        "strip_clip,clip",
        "strip_audio,audio",
        "strip_poll,poll",
        "strip_doc,doc",
        "strip_market,market",
        "strip_wiki,page",
        "strip_album,album",
        "strip_playlist,playlist",
        "strip_market_album,market_album"
    })
    void stripAttachmentTypes(String flag, String type) {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of("transform", Map.of(flag, true)));
        ContentTransformer.TransformResult result = ContentTransformer.transform(
                "текст",
                List.of(Map.of("type", type), Map.of("type", "link")),
                config,
                MacroExpander.Context.of("n", "id", "wall-1_1"));
        assertThat(result.attachments()).extracting(a -> a.get("type")).doesNotContain(type);
        assertThat(result.attachments()).extracting(a -> a.get("type")).doesNotContain("link");
    }

    @Test
    void wordReplaceAndRemoveKeywordsRussian() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of(
                        "word_replacements",
                        Map.of("впостер", "Posts", "VPoster", "Posts"),
                        "remove_keywords",
                        List.of("срочно"))));
        String text = ContentTransformer.transform("Срочно: впостер лучше VPoster", config);
        assertThat(text.toLowerCase(Locale.ROOT)).doesNotContain("срочно");
        assertThat(text).contains("Posts");
    }

    @Test
    void macrosInPrependAppend() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of(
                        "prepend_text",
                        "Источник [name_of_the_source] ([id_of_the_source])",
                        "append_text",
                        "пост [post_id_of_the_source] [rand]а|а[/rand]")));
        ContentTransformer.TransformResult result = ContentTransformer.transform(
                "тело", List.of(), config, MacroExpander.Context.of("Новости", "-123", "wall-123_9"));
        assertThat(result.text()).contains("Источник Новости (-123)");
        assertThat(result.text()).contains("пост wall-123_9");
        assertThat(result.text()).contains("тело");
    }

    @Test
    void attachWhenNoAttachmentsOnly() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of(
                        "attach_when_no_attachments",
                        true,
                        "attached_attachments",
                        List.of(Map.of("type", "photo", "id", "photo1")))));
        ContentTransformer.TransformResult empty =
                ContentTransformer.transform("t", List.of(), config, MacroExpander.Context.of("", "", ""));
        assertThat(empty.attachments()).hasSize(1);
        ContentTransformer.TransformResult nonempty = ContentTransformer.transform(
                "t", List.of(Map.of("type", "video")), config, MacroExpander.Context.of("", "", ""));
        assertThat(nonempty.attachments())
                .hasSize(1)
                .extracting(a -> a.get("type"))
                .containsExactly("video");
    }

    @Test
    void firstCommentDraftPendingBe23() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "first_comment",
                Map.of("enabled", true, "text", "Коммент от [name_of_the_source]", "pending_be23", true)));
        String draft = ContentTransformer.firstCommentDraft(config, MacroExpander.Context.of("Src", "-1", "wall-1_1"));
        assertThat(draft).isEqualTo("Коммент от Src");
        assertThat(GrabberConfigSupport.firstComment(config).get("pending_be23"))
                .isEqualTo(true);
    }

    @Test
    void stripVideoKeepsClipsAndViceVersa() {
        List<Map<String, Object>> atts = List.of(
                Map.of("type", "video", "id", "video-1_1"),
                Map.of("type", "video", "id", "video-1_2", "is_clip", true));
        ContentTransformer.TransformResult noVideo = ContentTransformer.transform(
                "t",
                atts,
                GrabberConfigSupport.withDefaults(Map.of("transform", Map.of("strip_video", true))),
                MacroExpander.Context.of("n", "id", "wall-1_1"));
        assertThat(noVideo.attachments()).extracting(a -> a.get("id")).containsExactly("video-1_2");
        ContentTransformer.TransformResult noClip = ContentTransformer.transform(
                "t",
                atts,
                GrabberConfigSupport.withDefaults(Map.of("transform", Map.of("strip_clip", true))),
                MacroExpander.Context.of("n", "id", "wall-1_1"));
        assertThat(noClip.attachments()).extracting(a -> a.get("id")).containsExactly("video-1_1");
    }

    @Test
    void stripWikiKeepsArticlesAndStripLinksRemovesLinkAttachments() {
        List<Map<String, Object>> atts = List.of(
                Map.of("type", "page"), Map.of("type", "article"), Map.of("type", "link"), Map.of("type", "photo"));
        ContentTransformer.TransformResult result = ContentTransformer.transform(
                "см https://example.com",
                atts,
                GrabberConfigSupport.withDefaults(
                        Map.of("transform", Map.of("strip_wiki", true, "strip_all_links", true))),
                MacroExpander.Context.of("n", "id", "wall-1_1"));
        assertThat(result.attachments()).extracting(a -> a.get("type")).containsExactly("article", "photo");
        assertThat(result.text()).doesNotContain("example.com");
    }

    @Test
    @DisplayName("strip links removes source URLs; attribution permalink is added afterwards")
    void stripLinksKeepsSourceAttributionUrl() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of("strip_all_links", true),
                "attribution",
                Map.of("enabled", true, "template", "Источник: {source_name} — {source_url}")));
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-123", "wall-123_9");
        ContentTransformer.TransformResult transformed = ContentTransformer.transform(
                "Смотрите clck.ru/3WeiDW и https://example.com/page и «Путешествуем.РФ»",
                List.of(Map.of("type", "link", "url", "https://example.com/page"), Map.of("type", "photo")),
                config,
                ctx);
        assertThat(transformed.text())
                .doesNotContain("clck.ru")
                .doesNotContain("example.com")
                .doesNotContain("Путешествуем")
                .contains("Смотрите");
        assertThat(transformed.attachments()).extracting(a -> a.get("type")).containsExactly("photo");

        String published = ContentTransformer.withAttribution(
                transformed.text(), config, "Новости района", "https://vk.com/wall-123_9");
        assertThat(published).contains("https://vk.com/wall-123_9");
        assertThat(published).contains("Источник: Новости района");
        assertThat(published).doesNotContain("clck.ru").doesNotContain("example.com/page");
    }

    @Test
    void stripLinksThenLinkToSourceKeepsGrabberPermalink() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform", Map.of("strip_all_links", true, "link_to_source", true),
                "attribution", Map.of("enabled", true, "template", "Источник: {source_name}")));
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-1", "wall-1_2");
        ContentTransformer.TransformResult transformed =
                ContentTransformer.transform("Текст https://spam.example/x", List.of(), config, ctx);
        assertThat(transformed.text()).doesNotContain("spam.example");
        assertThat(transformed.text()).contains("https://vk.com/wall-1_2");
    }

    @Test
    @DisplayName("strip links unwraps VK mentions; source attribution is appended afterwards")
    void stripLinksUnwrapsVkMentionsAndKeepsSourceAttribution() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform",
                Map.of("strip_all_links", true, "link_to_source", true),
                "attribution",
                Map.of("enabled", true, "template", "Источник: {source_name}")));
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-123", "wall-123_9");
        ContentTransformer.TransformResult transformed = ContentTransformer.transform(
                "Набор для [club123|волонтёров культуры] и [id7|Иван]", List.of(), config, ctx);
        assertThat(transformed.text())
                .doesNotContain("[club123|")
                .doesNotContain("[id7|")
                .contains("волонтёров культуры")
                .contains("Иван")
                .contains("https://vk.com/wall-123_9");

        String published = ContentTransformer.withAttribution(
                transformed.text(), config, "Новости района", "https://vk.com/wall-123_9");
        assertThat(published).contains("Источник: Новости района");
        assertThat(published).contains("https://vk.com/wall-123_9");
        assertThat(published).contains("волонтёров культуры");
        assertThat(published).doesNotContain("[club123|волонтёров культуры]");
    }

    @Test
    void stripMentionsRemovesVkWikiMentions() {
        Map<String, Object> config =
                GrabberConfigSupport.withDefaults(Map.of("transform", Map.of("strip_mentions", true)));
        String text = ContentTransformer.transform("Привет [id1|Иван] и [club2|Клуб], @admin", config);
        assertThat(text)
                .doesNotContain("[id1|Иван]")
                .doesNotContain("[club2|Клуб]")
                .doesNotContain("@admin");
        assertThat(text).contains("Привет");
    }

    @Test
    void linkToSourceDoesNotDuplicateAttributionUrl() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform", Map.of("link_to_source", true),
                "attribution", Map.of("enabled", true, "template", "Источник: {source_name} — {source_url}")));
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-179558469", "wall-179558469_7189");
        ContentTransformer.TransformResult transformed =
                ContentTransformer.transform("Текст поста", List.of(), config, ctx);
        assertThat(transformed.text()).doesNotContain("https://vk.com/wall-179558469_7189");
        String published = ContentTransformer.withAttribution(
                transformed.text(), config, "Новости района", "https://vk.com/wall-179558469_7189");
        assertThat(published).isEqualTo("Текст поста\n\nИсточник: Новости района — https://vk.com/wall-179558469_7189");
        assertThat(published.split("https://vk.com/wall-179558469_7189", -1)).hasSize(2);
        String again = ContentTransformer.withAttribution(
                published, config, "Новости района", "https://vk.com/wall-179558469_7189");
        assertThat(again).isEqualTo(published);
    }

    @Test
    void linkToSourceStillAppendsWhenAttributionHasNoUrl() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform", Map.of("link_to_source", true),
                "attribution", Map.of("enabled", true, "template", "Источник: {source_name}")));
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-1", "wall-1_2");
        ContentTransformer.TransformResult transformed = ContentTransformer.transform("Текст", List.of(), config, ctx);
        assertThat(transformed.text()).contains("https://vk.com/wall-1_2");
    }

    @Test
    @DisplayName("copied post keeps only the source URL after leftover links are stripped")
    void publishedTextKeepsOnlySourceUrl() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of());
        MacroExpander.Context ctx = MacroExpander.Context.of("Новости", "-123", "wall-123_9");
        ContentTransformer.TransformResult transformed =
                ContentTransformer.transform("Новость без чужих ссылок", List.of(Map.of("type", "photo")), config, ctx);
        String published = ContentTransformer.withAttribution(
                transformed.text(), config, "Новости района", "https://vk.com/wall-123_9");
        assertThat(published).contains("Новость без чужих ссылок");
        assertThat(published).contains("https://vk.com/wall-123_9");
        assertThat(published.replace("https://vk.com/wall-123_9", "")).doesNotContain("http");

        String leaked = ContentTransformer.withAttribution(
                "Текст https://spam.example/x и [club1|Клуб]", config, "Новости района", "https://vk.com/wall-123_9");
        assertThat(leaked).doesNotContain("spam.example");
        assertThat(leaked).doesNotContain("[club1|");
        assertThat(leaked).contains("Клуб");
        assertThat(leaked).contains("https://vk.com/wall-123_9");
        assertThat(leaked.replace("https://vk.com/wall-123_9", "")).doesNotContain("http");
    }

    @Test
    void transformIsIdempotentForLegacyAttachedAttachments() {
        Map<String, Object> config = GrabberConfigSupport.withDefaults(Map.of(
                "transform", Map.of("attached_attachments", List.of(Map.of("type", "photo", "id", "photo-1_9")))));
        MacroExpander.Context ctx = MacroExpander.Context.of("n", "id", "wall-1_1");
        ContentTransformer.TransformResult once = ContentTransformer.transform("t", List.of(), config, ctx);
        ContentTransformer.TransformResult twice =
                ContentTransformer.transform(once.text(), once.attachments(), config, ctx);
        assertThat(twice.attachments()).hasSize(1);
    }
}
