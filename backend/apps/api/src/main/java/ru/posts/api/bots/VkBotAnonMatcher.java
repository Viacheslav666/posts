package ru.posts.api.bots;

import java.util.List;
import java.util.Optional;
import ru.posts.persistence.entity.VkBotAnonSessionEntity;

/** Pairs anonymous chat users by gender preference. */
public final class VkBotAnonMatcher {

    private VkBotAnonMatcher() {}

    public static Optional<VkBotAnonSessionEntity> findPartner(
            VkBotAnonSessionEntity seeker, List<VkBotAnonSessionEntity> queue) {
        if (seeker == null || queue == null) {
            return Optional.empty();
        }
        for (VkBotAnonSessionEntity candidate : queue) {
            if (candidate.getUserId() == seeker.getUserId()) {
                continue;
            }
            if (!"queued".equals(candidate.getStatus())) {
                continue;
            }
            if (compatible(seeker, candidate) && compatible(candidate, seeker)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    public static boolean compatible(VkBotAnonSessionEntity seeker, VkBotAnonSessionEntity candidate) {
        String preferred = blankToAny(seeker.getPreferredGender());
        String gender = blankToAny(candidate.getGender());
        return "any".equals(preferred) || preferred.equals(gender);
    }

    private static String blankToAny(String value) {
        return value == null || value.isBlank() ? "any" : value;
    }
}
