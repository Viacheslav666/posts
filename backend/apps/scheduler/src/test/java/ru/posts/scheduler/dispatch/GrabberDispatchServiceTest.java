package ru.posts.scheduler.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.jdbc.GrabberRunQueueJdbc;
import ru.posts.scheduler.config.SchedulerProperties;

class GrabberDispatchServiceTest {

    @Test
    void dispatchClearsExpiredPausesBeforeClaimingDueRules() {
        GrabberRunQueueJdbc queue = mock(GrabberRunQueueJdbc.class);
        SchedulerProperties properties = mock(SchedulerProperties.class);
        when(properties.batchSize()).thenReturn(50);
        when(queue.clearExpiredRateLimitPauses(any())).thenReturn(2);
        when(queue.dispatchDue(anyInt(), any(), any())).thenReturn(1);
        when(queue.republishStuck(any(), any())).thenReturn(0);

        GrabberDispatchService service = new GrabberDispatchService(queue, properties);
        assertThat(service.dispatchDueRules()).isEqualTo(1);

        verify(queue).clearExpiredRateLimitPauses(any(Instant.class));
        verify(queue).dispatchDue(anyInt(), any(Instant.class), any(Instant.class));
    }

    @Test
    void dispatchDoesNotClaimWhenTheQueueReportsNoDueRules() {
        GrabberRunQueueJdbc queue = mock(GrabberRunQueueJdbc.class);
        SchedulerProperties properties = mock(SchedulerProperties.class);
        when(properties.batchSize()).thenReturn(50);
        when(queue.clearExpiredRateLimitPauses(any())).thenReturn(0);
        when(queue.dispatchDue(anyInt(), any(), any())).thenReturn(0);
        when(queue.republishStuck(any(), any())).thenReturn(0);

        GrabberDispatchService service = new GrabberDispatchService(queue, properties);
        assertThat(service.dispatchDueRules()).isEqualTo(0);
        verify(queue).dispatchDue(anyInt(), any(Instant.class), any(Instant.class));
    }
}
