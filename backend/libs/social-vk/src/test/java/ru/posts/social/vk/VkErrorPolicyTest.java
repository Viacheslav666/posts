package ru.posts.social.vk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;

class VkErrorPolicyTest {

    @Test
    void photosError15WithoutScopeIsMissingScopeAndNotReauth() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "photos.getWallUploadServer",
                15,
                "Access denied: method is unavailable with current scopes",
                Set.of("wall", "groups"));

        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMANENT);
        assertThat(decision.reasonCode()).isEqualTo("missing_scope:photos");
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void photosError15WithScopeIsDenialNotReauth() {
        VkErrorPolicy.Decision decision =
                VkErrorPolicy.decide("photos.getWallUploadServer", 15, "Access denied", Set.of("photos", "wall"));

        assertThat(decision.reasonCode()).isEqualTo("vk_denied:photos.getWallUploadServer:15");
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void wallError15DoesNotAskForReauth() {
        VkErrorPolicy.Decision decision =
                VkErrorPolicy.decide("wall.post", 15, "Access denied", Set.of("wall", "groups"));

        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMANENT);
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void authCodesAskForReauth() {
        assertThat(VkErrorPolicy.decide("wall.post", 5, "User authorization failed", Set.of("wall"))
                        .reauthChannel())
                .isTrue();
        assertThat(VkErrorPolicy.decide("wall.post", 1051, "profile", Set.of("wall"))
                        .errorClass())
                .isEqualTo(ErrorClass.AUTH);
    }

    @Test
    void channelAccessAndRateLimit() {
        assertThat(VkErrorPolicy.decide("wall.post", 203, "access", Set.of("wall"))
                        .reasonCode())
                .isEqualTo("channel_access");
        assertThat(VkErrorPolicy.decide("wall.post", 203, "access", Set.of("wall"))
                        .reauthChannel())
                .isFalse();
        assertThat(VkErrorPolicy.decide("wall.post", 6, "too many", Set.of()).errorClass())
                .isEqualTo(ErrorClass.RATE_LIMITED);
    }
}
