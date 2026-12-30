package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;

class VkOverdueWaitingPermissionsSchedulerTest {

    private final VkAccountIncidentJdbc incidents = mock(VkAccountIncidentJdbc.class);
    private final VkOverdueWaitingPermissionsScheduler scheduler = new VkOverdueWaitingPermissionsScheduler(incidents);

    @Test
    void cancelsEachAccountSeparatelyAndOneFailureDoesNotStopOthers() {
        Instant now = Instant.parse("2026-12-30T06:00:00Z");
        UUID failing = UUID.randomUUID();
        UUID healthy = UUID.randomUUID();
        when(incidents.accountsWithExpiredWaitingPermissions(now)).thenReturn(List.of(failing, healthy));
        when(incidents.cancelExpiredWaitingPermissions(failing, now)).thenThrow(new IllegalStateException("db"));
        when(incidents.cancelExpiredWaitingPermissions(healthy, now)).thenReturn(3);

        assertThat(scheduler.cancelExpired(now)).isEqualTo(3);

        verify(incidents).cancelExpiredWaitingPermissions(failing, now);
        verify(incidents).cancelExpiredWaitingPermissions(healthy, now);
    }

    @Test
    void doesNothingWhenNoAccountHasExpiredWaitingPublications() {
        Instant now = Instant.parse("2026-12-30T06:00:00Z");
        when(incidents.accountsWithExpiredWaitingPermissions(now)).thenReturn(List.of());

        assertThat(scheduler.cancelExpired(now)).isZero();

        verify(incidents, never()).cancelExpiredWaitingPermissions(any(), eq(now));
    }
}
