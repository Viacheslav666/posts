package ru.posts.publisher.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class VkAccountBreakersTest {
    @Test
    void vkRejectionsOnlyOpenTheAffectedAccount() {
        var pool = new VkAccountBreakers();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var failure = new SocialApiException(ErrorClass.RATE_LIMITED, "slow down");
        var shared = CircuitBreaker.of(
                "social-vk",
                io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.custom()
                        .minimumNumberOfCalls(5)
                        .ignoreException(VkAccountBreakers::localFailure)
                        .build());
        for (int i = 0; i < 5; i++) {
            shared.onError(1, TimeUnit.MILLISECONDS, failure);
            pool.forAccount(a).onError(1, TimeUnit.MILLISECONDS, failure);
        }
        assertThat(pool.forAccount(a).tryAcquirePermission()).isFalse();
        assertThat(pool.forAccount(b).tryAcquirePermission()).isTrue();
        assertThat(shared.tryAcquirePermission()).isTrue();
        assertThat(VkAccountBreakers.localFailure(new SocialApiException(ErrorClass.RETRYABLE, "transport")))
                .isFalse();
    }
}
