package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;

class VkGrabberSafeQueueSchedulerTest {

    @Test
    void autoConfigurationRegistersSchedulerBeanWhenQueueJdbcIsPresent() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VkSchedulerAutoConfiguration.class))
                .withBean(VkGrabberQueueJdbc.class, () -> queueJdbc)
                .withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new)
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(VkGrabberSafeQueueScheduler.class);
                });
    }

    @Test
    void runMaintenanceExpiresAndFlagsStuckUnknownOutcomeAndRecordsMetrics() {
        VkGrabberQueueJdbc queueJdbc = mock(VkGrabberQueueJdbc.class);
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        when(queueJdbc.expireStaleGrabberReservations(now)).thenReturn(3);
        when(queueJdbc.flagStuckUnknownOutcome(any(), any())).thenReturn(2);

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        VkGrabberSafeQueueScheduler scheduler = new VkGrabberSafeQueueScheduler(queueJdbc, registry);

        var res = scheduler.runMaintenance(now);
        assertThat(res.expired()).isEqualTo(3);
        assertThat(res.stuckUnknownOutcome()).isEqualTo(2);
        assertThat(registry.counter("posts.vk.grabber.safe_queue.expired").count())
                .isEqualTo(3.0);
        assertThat(registry.counter("posts.vk.grabber.safe_queue.unknown_outcome_stuck")
                        .count())
                .isEqualTo(2.0);
    }
}
