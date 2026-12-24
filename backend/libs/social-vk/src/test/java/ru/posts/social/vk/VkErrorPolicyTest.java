package ru.posts.social.vk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;

class VkErrorPolicyTest {

    private static final Set<String> WALL_STORED = Set.of("wall", "groups", "vkid.personal_info");

    @Test
    void wallPost15Subcode1133IsTokenScopeDenialEvenWhenWallIsStored() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "wall.post",
                15,
                "1133",
                "no access to call this method. It cannot be called with current scopes. vk2.a.SECRETTOKEN",
                WALL_STORED,
                4);

        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMISSION);
        assertThat(decision.reasonCode()).isEqualTo("token_scope_denied:wall");
        assertThat(decision.reauthChannel()).isFalse();
        assertThat(decision.tokenVersion()).isEqualTo(4);
        assertThat(decision.reasonCode()).doesNotContain("SECRETTOKEN");
    }

    @Test
    void generic15WithoutScopeSignalDoesNotAskToReconnect() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide("wall.post", 15, null, "Access denied", WALL_STORED, 2);

        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMANENT);
        assertThat(decision.reasonCode()).isEqualTo("vk_unknown:wall.post:15");
        assertThat(decision.reauthChannel()).isFalse();
        assertThat(decision.tokenVersion()).isEqualTo(2);
    }

    @Test
    void code15NeverRequestsReauth() {
        assertThat(VkErrorPolicy.decide("wall.post", 15, "1133", "current scopes", WALL_STORED, 1)
                        .reauthChannel())
                .isFalse();
        assertThat(VkErrorPolicy.decide("wall.post", 15, null, "Access denied", Set.of(), null)
                        .reauthChannel())
                .isFalse();
        assertThat(VkErrorPolicy.decide("wall.post", 15, null, "Access denied: only group admins", Set.of("wall"), 1)
                        .reauthChannel())
                .isFalse();
        assertThat(VkErrorPolicy.decide("photos.getWallUploadServer", 15, "1133", "current scopes", Set.of("wall"), 1)
                        .reauthChannel())
                .isFalse();
    }

    @Test
    void communityDenialIsSeparateFromScopeDenial() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "wall.post", 15, null, "Access denied: only group admins can post to this community", WALL_STORED, 1);

        assertThat(decision.reasonCode()).isEqualTo("community_access");
        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMANENT);
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void photosError15WithoutScopeIsMissingScopeAndNotReauth() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "photos.getWallUploadServer",
                15,
                "Access denied: method is unavailable with current scopes",
                Set.of("wall", "groups"));

        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMISSION);
        assertThat(decision.reasonCode()).isEqualTo("missing_scope:photos");
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void photosError15WithScopeIsUnknownNotReauth() {
        VkErrorPolicy.Decision decision =
                VkErrorPolicy.decide("photos.getWallUploadServer", 15, "Access denied", Set.of("photos", "wall"));

        assertThat(decision.reasonCode()).isEqualTo("vk_unknown:photos.getWallUploadServer:15");
        assertThat(decision.reauthChannel()).isFalse();
    }

    @Test
    void photosSubcode1133IsAttachmentRightEvenWhenPhotosWasStored() {
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                "photos.getWallUploadServer",
                15,
                "1133",
                "no access to call this method. It cannot be called with current scopes",
                Set.of("photos", "wall"),
                3);

        assertThat(decision.reasonCode()).isEqualTo("missing_scope:photos");
        assertThat(decision.errorClass()).isEqualTo(ErrorClass.PERMISSION);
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
    void expiredAndRevokedTokensAreSeparateFromError15() {
        VkErrorPolicy.Decision expired = VkErrorPolicy.decide(
                "wall.post", 5, null, "User authorization failed: access_token has expired", WALL_STORED, 8);
        assertThat(expired.reasonCode()).isEqualTo("token_expired");
        assertThat(expired.errorClass()).isEqualTo(ErrorClass.AUTH);
        assertThat(expired.reauthChannel()).isTrue();
        assertThat(expired.tokenVersion()).isEqualTo(8);

        VkErrorPolicy.Decision revoked = VkErrorPolicy.decide(
                "wall.post", 5, null, "User authorization failed: token revoked", Set.of("wall"), 8);
        assertThat(revoked.reasonCode()).isEqualTo("token_revoked");
        assertThat(revoked.reauthChannel()).isTrue();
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
        assertThat(VkErrorPolicy.decide("wall.post", 29, "Rate limit reached", Set.of())
                        .errorClass())
                .isEqualTo(ErrorClass.RATE_LIMITED);
        assertThat(VkErrorPolicy.decide("wall.post", 29, "Rate limit reached", Set.of())
                        .reasonCode())
                .isEqualTo("rate_limited");
    }
}
