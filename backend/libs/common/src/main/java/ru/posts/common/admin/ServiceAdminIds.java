package ru.posts.common.admin;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Parses {@code POSTS_ADMIN_USER_IDS}: comma-separated UUID, cabinet number, or external VK id. */
public final class ServiceAdminIds {

    private ServiceAdminIds() {}

    public static Set<String> parse(String raw) {
        Set<String> ids = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return ids;
        }
        for (String part : raw.split(",")) {
            String token = part.trim();
            if (!token.isEmpty()) {
                ids.add(token.toLowerCase(Locale.ROOT));
            }
        }
        return ids;
    }

    public static boolean matches(Set<String> configured, UUID userId, Long cabinetId, Collection<String> externalIds) {
        if (configured == null || configured.isEmpty()) {
            return false;
        }
        if (userId != null && configured.contains(userId.toString().toLowerCase(Locale.ROOT))) {
            return true;
        }
        if (cabinetId != null && configured.contains(Long.toString(cabinetId))) {
            return true;
        }
        if (externalIds != null) {
            for (String externalId : externalIds) {
                if (externalId != null && configured.contains(externalId.trim().toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }
}
