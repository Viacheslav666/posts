package ru.posts.publisher.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import ru.posts.persistence.jdbc.PublicationLifecycleJdbc;
import ru.posts.persistence.vkqueue.VkGrabberQueueJdbc;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.publisher.service.VkGrabberUnknownOutcomeReconciler;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.max.config.MaxSocialAutoConfiguration;
import ru.posts.social.ok.config.OkSocialAutoConfiguration;
import ru.posts.social.telegram.config.TelegramSocialAutoConfiguration;
import ru.posts.social.vk.config.VkSocialAutoConfiguration;

/**
 * Loads the real social auto-configuration chain that creates {@link SocialAdapter}. The adapter is
 * registered by {@link VkSocialAutoConfiguration}, which sorts after
 * {@link VkGrabberReconcileAutoConfiguration}; a {@code @ConditionalOnBean(SocialAdapter.class)} on the
 * reconciler therefore never matched in the real publisher and the job was never created.
 */
@ExtendWith(OutputCaptureExtension.class)
class VkGrabberReconcileAutoConfigurationTest {

    private static TransactionTemplate noopTx() {
        return new TransactionTemplate(new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        });
    }

    private ApplicationContextRunner runner(Class<?>... autoConfigurations) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(autoConfigurations))
                .withBean(VkGrabberQueueJdbc.class, () -> mock(VkGrabberQueueJdbc.class))
                .withBean(ChannelAccessResolver.class, () -> mock(ChannelAccessResolver.class))
                .withBean(PublicationLifecycleJdbc.class, () -> mock(PublicationLifecycleJdbc.class))
                .withBean(TransactionTemplate.class, VkGrabberReconcileAutoConfigurationTest::noopTx);
    }

    private static final Class<?>[] SOCIAL = {
        VkSocialAutoConfiguration.class,
        OkSocialAutoConfiguration.class,
        MaxSocialAutoConfiguration.class,
        TelegramSocialAutoConfiguration.class
    };

    @Test
    void reconcilerIsCreatedWithRealSocialAutoConfigurationsInAnyOrder(CapturedOutput output) {
        Class<?>[][] orders = {
            concat(SOCIAL, VkGrabberReconcileAutoConfiguration.class),
            concat(new Class<?>[] {VkGrabberReconcileAutoConfiguration.class}, SOCIAL),
            {
                OkSocialAutoConfiguration.class,
                VkGrabberReconcileAutoConfiguration.class,
                TelegramSocialAutoConfiguration.class,
                VkSocialAutoConfiguration.class,
                MaxSocialAutoConfiguration.class
            }
        };
        for (Class<?>[] order : orders) {
            runner(order)
                    .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                    .withPropertyValues("posts.publisher.network=vk")
                    .run(ctx -> {
                        assertThat(ctx).hasNotFailed();
                        assertThat(ctx).hasSingleBean(SocialAdapter.class);
                        assertThat(ctx).hasSingleBean(VkGrabberUnknownOutcomeReconciler.class);
                        assertThat(ctx.getBean(VkGrabberUnknownOutcomeReconciler.class)
                                        .hasSocialAdapter())
                                .isTrue();
                    });
        }
        // PostConstruct of the reconciler logs the enabled line (context refresh runs it).
        runner(concat(SOCIAL, VkGrabberReconcileAutoConfiguration.class))
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withPropertyValues("posts.publisher.network=vk")
                .run(ctx -> assertThat(ctx).hasSingleBean(VkGrabberUnknownOutcomeReconciler.class));
        assertThat(output).contains("vk.publisher.job.enabled job=vk.grabber.unknown_outcome_reconcile");
    }

    @Test
    void disabledReconcilerLogsReason(CapturedOutput output) {
        runner(concat(SOCIAL, VkGrabberReconcileAutoConfiguration.class))
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withPropertyValues(
                        "posts.publisher.network=vk", "posts.vk.grabber-unknown-outcome-reconcile.enabled=false")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(VkGrabberUnknownOutcomeReconciler.class);
                    ctx.publishEvent(new org.springframework.boot.context.event.ApplicationReadyEvent(
                            new org.springframework.boot.SpringApplication(VkGrabberReconcileAutoConfiguration.class),
                            new String[0],
                            ctx.getSourceApplicationContext(),
                            java.time.Duration.ZERO));
                });
        assertThat(output)
                .contains(
                        "vk.publisher.job.disabled job=vk.grabber.unknown_outcome_reconcile reason=posts.vk.grabber-unknown-outcome-reconcile.enabled=false");
    }

    @Test
    void nonVkPublisherDoesNotCreateReconciler() {
        runner(concat(SOCIAL, VkGrabberReconcileAutoConfiguration.class))
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withPropertyValues("posts.publisher.network=ok")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(VkGrabberUnknownOutcomeReconciler.class);
                });
    }

    private static Class<?>[] concat(Class<?>[] a, Class<?>... b) {
        Class<?>[] out = new Class<?>[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
