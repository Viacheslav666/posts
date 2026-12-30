package ru.posts.publisher.service;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.UUID;
import ru.posts.social.api.SocialApiException;

/** Bounded, process-local protection. Durable VK pauses are enforced separately by SafeScheduleFuse. */
public final class VkAccountBreakers {
    private static final CircuitBreakerConfig CONFIG = CircuitBreakerConfig.custom()
            .minimumNumberOfCalls(5)
            .slidingWindowSize(20)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .ignoreException(error -> !localFailure(error)
                    || PublicationProcessor.isInternalLimiterRefusal((SocialApiException) error)
                    || ((SocialApiException) error).errorClass() == ru.posts.social.api.ErrorClass.PERMANENT)
            .build();
    private final LinkedHashMap<UUID, CircuitBreaker> breakers = new LinkedHashMap<>(64, 0.75f, true);

    synchronized CircuitBreaker forAccount(UUID id) {
        // Not registered in the global metrics registry: account IDs must not leak into tags.
        var breaker = breakers.computeIfAbsent(id, ignored -> CircuitBreaker.of("vk-account", CONFIG));
        if (breakers.size() > 4096) breakers.pollFirstEntry();
        return breaker;
    }

    public static boolean localFailure(Throwable error) {
        if (!(error instanceof SocialApiException social)) return false;
        return switch (social.errorClass()) {
            case AUTH, PERMISSION, RATE_LIMITED, PERMANENT -> true;
            default -> social.providerCode()
                    .filter(code -> java.util.Set.of("5", "9", "14", "29").contains(code))
                    .isPresent();
        };
    }
}
