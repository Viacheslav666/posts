package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class PublicationProcessorLimiterTest {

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
    void wallPermissionDenialCodesPauseTheAccount() {
        assertThat(PublicationProcessor.isWallPermissionDenial("7", "permission_denied"))
                .isTrue();
        assertThat(PublicationProcessor.isWallPermissionDenial("15", "vk_unknown:wall.post:15"))
                .isTrue();
        assertThat(PublicationProcessor.isWallPermissionDenial(null, "token_scope_denied:wall"))
                .isTrue();
        assertThat(PublicationProcessor.isWallPermissionDenial("5", "auth_failed"))
                .isFalse();
    }
}
