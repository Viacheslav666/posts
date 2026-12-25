package ru.posts.api.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.VkBotAnonSessionEntity;

class VkBotAnonMatcherTest {

    @Test
    void pairsCompatibleQueuedUsers() {
        VkBotAnonSessionEntity seeker = session(1, "male", "female", "queued");
        VkBotAnonSessionEntity other = session(2, "female", "male", "queued");
        VkBotAnonSessionEntity mismatch = session(3, "male", "male", "queued");

        assertThat(VkBotAnonMatcher.findPartner(seeker, List.of(mismatch, other)))
                .contains(other);
    }

    @Test
    void skipsSelfAndInactiveSessions() {
        VkBotAnonSessionEntity seeker = session(1, "female", "any", "queued");
        VkBotAnonSessionEntity self = session(1, "female", "any", "queued");
        VkBotAnonSessionEntity active = session(2, "male", "any", "active");

        assertThat(VkBotAnonMatcher.findPartner(seeker, List.of(self, active))).isEmpty();
    }

    private static VkBotAnonSessionEntity session(long userId, String gender, String preferred, String status) {
        VkBotAnonSessionEntity entity = new VkBotAnonSessionEntity();
        entity.setUserId(userId);
        entity.setGender(gender);
        entity.setPreferredGender(preferred);
        entity.setStatus(status);
        return entity;
    }
}
