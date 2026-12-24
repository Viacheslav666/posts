package ru.posts.social.vk;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class VkAttachmentRejectedTest {

    @Test
    void wallPostInvalidAttachmentIsRejected() {
        SocialApiException error = new SocialApiException(
                ErrorClass.PERMANENT,
                "One of the parameters specified was missing or invalid: invalid attachment",
                null,
                null,
                null,
                "100",
                "wall.post",
                null,
                "vk:100");
        assertThat(VkAttachmentRejected.matches(error)).isTrue();
    }

    @Test
    void unrelatedWallPostErrorIsNotAttachmentRejection() {
        SocialApiException error = new SocialApiException(
                ErrorClass.RATE_LIMITED, "Flood control", null, null, null, "9", "wall.post", null, "rate_limited");
        assertThat(VkAttachmentRejected.matches(error)).isFalse();
    }
}
