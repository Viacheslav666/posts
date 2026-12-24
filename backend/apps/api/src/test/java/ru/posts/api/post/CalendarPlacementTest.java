package ru.posts.api.post;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.PublicationEntity;

class CalendarPlacementTest {

    @Test
    void usesPublishedAtWhenScheduledAtMissing() {
        Instant publishedAt = Instant.parse("2026-12-10T09:30:00Z");
        PublicationEntity publication = publication("succeeded", publishedAt, publishedAt);

        assertThat(CalendarPlacement.displayAt(null, List.of(publication))).isEqualTo(publishedAt);
        assertThat(CalendarPlacement.latestPublishedAt(List.of(publication))).isEqualTo(publishedAt);
    }

    @Test
    void prefersPublishedAtOverScheduledAt() {
        Instant scheduledAt = Instant.parse("2026-12-09T09:30:00Z");
        Instant publishedAt = Instant.parse("2026-12-10T11:00:00Z");
        PublicationEntity publication = publication("succeeded", scheduledAt, publishedAt);

        assertThat(CalendarPlacement.displayAt(scheduledAt, List.of(publication)))
                .isEqualTo(publishedAt);
    }

    @Test
    void fallsBackToScheduledAtThenRunAt() {
        Instant scheduledAt = Instant.parse("2026-12-11T08:00:00Z");
        Instant runAt = Instant.parse("2026-12-11T08:05:00Z");
        PublicationEntity pending = publication("pending", runAt, null);

        assertThat(CalendarPlacement.displayAt(scheduledAt, List.of(pending))).isEqualTo(scheduledAt);
        assertThat(CalendarPlacement.displayAt(null, List.of(pending))).isEqualTo(runAt);
        assertThat(CalendarPlacement.displayAt(null, List.of())).isNull();
    }

    private static PublicationEntity publication(String state, Instant runAt, Instant publishedAt) {
        PublicationEntity entity = new PublicationEntity();
        entity.setState(state);
        entity.setRunAt(runAt);
        entity.setPublishedAt(publishedAt);
        return entity;
    }
}
