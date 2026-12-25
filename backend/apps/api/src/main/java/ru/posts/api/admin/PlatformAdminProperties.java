package ru.posts.api.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.platform")
public class PlatformAdminProperties {

    /**
     * Service administrator user ids. Comma-separated UUIDs from {@code POSTS_PLATFORM_ADMIN_IDS}.
     * Empty until the ids are provided after rollout.
     */
    private List<String> adminIds = new ArrayList<>();

    public List<String> getAdminIds() {
        return adminIds;
    }

    public void setAdminIds(List<String> adminIds) {
        this.adminIds = adminIds == null ? new ArrayList<>() : adminIds;
    }

    public boolean contains(UUID userId) {
        if (userId == null) {
            return false;
        }
        String needle = userId.toString();
        for (String raw : adminIds) {
            if (raw == null) {
                continue;
            }
            int start = 0;
            while (start <= raw.length()) {
                int comma = raw.indexOf(',', start);
                String part = (comma < 0 ? raw.substring(start) : raw.substring(start, comma)).trim();
                if (needle.equalsIgnoreCase(part)) {
                    return true;
                }
                if (comma < 0) {
                    break;
                }
                start = comma + 1;
            }
        }
        return false;
    }
}
