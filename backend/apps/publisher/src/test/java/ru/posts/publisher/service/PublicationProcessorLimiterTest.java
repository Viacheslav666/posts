package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class PublicationProcessorLimiterTest {
    @org.junit.jupiter.api.Test
    void authProbeIsScopedToVkCodeFive() {
        assertThat(PublicationProcessor.isUnconfirmedVkAuth("vk", "5", "post")).isTrue();
        assertThat(PublicationProcessor.isUnconfirmedVkAuth("vk", "5", "story")).isFalse();
        assertThat(PublicationProcessor.isUnconfirmedVkAuth("tg", "5", "post")).isFalse();
        assertThat(PublicationProcessor.isUnconfirmedVkAuth("vk", "15", "post")).isFalse();
        assertThat(PublicationProcessor.isUnconfirmedVkAuth("vk", null, "post")).isFalse();
    }

    @Test
    void localLimiterRefusalIsRecognized() {
        SocialApiException local = new SocialApiException(
                ErrorClass.RATE_LIMITED,
                "VK rate limit",
                429,
                Duration.ofMillis(200),
                null,
                "6",
                "wall.post",
                null,
                "local_rate_limited");
        SocialApiException remote = new SocialApiException(
                ErrorClass.RATE_LIMITED,
                "Too many requests per second",
                null,
                Duration.ofSeconds(5),
                null,
                "6",
                "wall.post",
                null,
                "rate_limited");

        assertThat(PublicationProcessor.isInternalLimiterRefusal(local)).isTrue();
        assertThat(PublicationProcessor.isInternalLimiterRefusal(remote)).isFalse();
        assertThat(PublicationProcessor.isInternalLimiterRefusal(null)).isFalse();
    }

    @Test
    void community1051WaitsWithoutDisablingTheAccountOrChangingProfilePolicy() {
        String group = ru.posts.social.vk.VkWallPostGate.COMMUNITY_WALL_MESSAGE;
        String profile = ru.posts.social.vk.VkWallPostGate.BLOCK_MESSAGE;
        assertThat(PublicationProcessor.isCommunityWallDenial("wall.post", "1051", group))
                .isTrue();
        assertThat(PublicationProcessor.isCommunityWallDenial("wall.post", "1051", profile))
                .isFalse();
        assertThat(PublicationProcessor.isCommunityWallDenial("video.save", "1051", group))
                .isFalse();
        assertThat(PublicationProcessor.isWallPermissionDenial("wall.post", "1051", null, "community_wall_denied"))
                .isFalse();
    }

    @Test
    void onlyRemoteWallScopeDenialPausesTheAccount() {
        assertThat(PublicationProcessor.isWallPermissionDenial("wall.post", "15", "1133", "token_scope_denied:wall"))
                .isTrue();
        for (String method :
                new String[] {"photos.getWallUploadServer", "photos.saveWallPhoto", "video.save", "docs.save"}) {
            assertThat(PublicationProcessor.isWallPermissionDenial(method, "15", "1133", "missing_scope:photos"))
                    .isFalse();
        }
        assertThat(PublicationProcessor.isWallPermissionDenial("wall.post", null, null, "missing_scope:wall"))
                .isFalse();
        assertThat(PublicationProcessor.isWallPermissionDenial("wall.post", "15", null, "vk_unknown:wall.post:15"))
                .isFalse();
        assertThat(PublicationProcessor.isWallPermissionDenial("wall.post", "7", null, "permission_denied"))
                .isFalse();
    }
}
