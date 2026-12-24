package ru.posts.api.post;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import ru.posts.persistence.entity.PublicationEntity;

/** Resolves the instant used to place a post on the content calendar. */
public final class CalendarPlacement {

    private CalendarPlacement() {}

    /**
     * Published posts sit on the latest succeeded {@code published_at}. Otherwise the scheduled
     * time is used, then the earliest publication {@code run_at}.
     */
    public static Instant displayAt(Instant scheduledAt, List<PublicationEntity> publications) {
        Instant publishedAt = latestPublishedAt(publications);
        if (publishedAt != null) {
            return publishedAt;
        }
        if (scheduledAt != null) {
            return scheduledAt;
        }
        if (publications == null || publications.isEmpty()) {
            return null;
        }
        return publications.stream()
                .map(PublicationEntity::getRunAt)
                .filter(Objects::nonNull)
                .min(Instant::compareTo)
                .orElse(null);
    }

    public static Instant latestPublishedAt(List<PublicationEntity> publications) {
        if (publications == null || publications.isEmpty()) {
            return null;
        }
        return publications.stream()
                .filter(p -> "succeeded".equals(p.getState()))
                .map(PublicationEntity::getPublishedAt)
                .filter(Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(null);
    }
}
