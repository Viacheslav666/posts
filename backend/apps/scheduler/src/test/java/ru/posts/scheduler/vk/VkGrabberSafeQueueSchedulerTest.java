package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

class VkGrabberSafeQueueSchedulerTest {

    @Test
    void autoConfigurationRegistersSchedulerBeanAndLogsBacklogCountWithFreshnessOffByDefault() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        when(queueJdbc.countStaleGrabberDeliveries(any())).thenReturn(42);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VkSchedulerAutoConfiguration.class))
                .withBean(VkGrabberQueueJdbc.class, () -> queueJdbc)
                .withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new)
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(VkGrabberSafeQueueScheduler.class);
                    VkGrabberSafeQueueScheduler bean = ctx.getBean(VkGrabberSafeQueueScheduler.class);
                    assertThat(bean.isFreshnessEnabled()).isFalse();
                    verify(queueJdbc).countStaleGrabberDeliveries(any());
                });
    }

    @Test
    void runMaintenanceWithFreshnessOffRunsBootstrapAndModeOnReservationsOnly() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        when(queueJdbc.bootstrapAllEnabledAccounts(now, null)).thenReturn(new VkGrabberQueueJdbc.BootstrapResult(1, 2));
        when(queueJdbc.expireStaleGrabberReservations(now)).thenReturn(3);
        when(queueJdbc.flagStuckUnknownOutcome(any(), any())).thenReturn(2);

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        VkGrabberSafeQueueScheduler scheduler = new VkGrabberSafeQueueScheduler(queueJdbc, registry);

        var res = scheduler.runMaintenance(now);
        assertThat(res.expired()).isEqualTo(3);
        assertThat(res.stuckUnknownOutcome()).isEqualTo(2);
        verify(queueJdbc).bootstrapAllEnabledAccounts(now, null);
        verify(queueJdbc).expireStaleGrabberReservations(now);
        verify(queueJdbc, never()).expireStaleGrabberDeliveries(any());
        assertThat(registry.counter("posts.vk.grabber.safe_queue.expired").count())
                .isEqualTo(3.0);
        assertThat(registry.counter("posts.vk.grabber.safe_queue.unknown_outcome_stuck")
                        .count())
                .isEqualTo(2.0);
    }

    @Test
    void runMaintenanceWithFreshnessOnCallsModeIndependentExpirySweep() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        when(queueJdbc.bootstrapAllEnabledAccounts(now, null)).thenReturn(new VkGrabberQueueJdbc.BootstrapResult(0, 0));
        when(queueJdbc.expireStaleGrabberDeliveries(now)).thenReturn(7);
        when(queueJdbc.flagStuckUnknownOutcome(any(), any())).thenReturn(0);

        VkGrabberSafeQueueScheduler scheduler = new VkGrabberSafeQueueScheduler(queueJdbc, new SimpleMeterRegistry());
        scheduler.setFreshnessEnabled(true);

        var res = scheduler.runMaintenance(now);
        assertThat(res.expired()).isEqualTo(7);
        verify(queueJdbc).expireStaleGrabberDeliveries(now);
        verify(queueJdbc, never()).expireStaleGrabberReservations(any());
    }
}
