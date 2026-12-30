package ru.posts.security.oauth;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Low-cardinality VK ID token metrics. User, workspace and social-account identifiers are never
 * used as labels.
 */
public final class VkTokenMetrics {

    public static final String REFRESH_TOTAL = "vk_token_refresh_total";
    public static final String REFRESH_FAILURES_TOTAL = "vk_token_refresh_failures_total";
    public static final String SCOPE_LOSS_TOTAL = "vk_token_scope_loss_total";
    public static final String SCOPE_NARROWED_TOTAL = "vk_token_refresh_scope_narrowed_total";
    public static final String ACCOUNTS_MISSING_SCOPES = "vk_accounts_missing_scopes";
    public static final String PUBLICATIONS_WAITING_PERMISSIONS = "vk_publications_waiting_permissions";
    public static final String REFRESH_DURATION = "vk_refresh_duration_seconds";

    private static final Set<String> STRATEGIES = Set.of("LEGACY", "NO_SCOPE", "SDK_COMPATIBLE", "unknown");
    private static final Set<String> OUTCOMES = Set.of(
            "success",
            "failure",
            "stale",
            "unconfirmed",
            "scope_loss",
            "skipped",
            "scope_narrowed_retrying",
            "scope_recovered");
    private static final Set<String> NARROWED_OUTCOMES = Set.of("retrying", "recovered", "final_loss");
    private static final Set<String> FAILURE_REASONS = Set.of(
            "timeout",
            "invalid_grant",
            "invalid_scope",
            "http",
            "config",
            "unknown_strategy",
            "state_mismatch",
            "empty",
            "refresh_uncertain",
            "refresh_scope_narrowed");
    private static final Set<String> SCOPES = Set.of("wall", "groups", "photos", "video", "docs", "stories", "other");
    private static final Set<String> FORBIDDEN_LABELS =
            Set.of("social_account_id", "user_id", "workspace_id", "account_id", "channel_id");

    private final MeterRegistry registry;
    private final AtomicLong missingScopes = new AtomicLong();
    private final AtomicLong waitingPermissions = new AtomicLong();
    private volatile LongSupplier missingScopesSupplier;
    private volatile LongSupplier waitingSupplier;

    public VkTokenMetrics(MeterRegistry registry) {
        this.registry = registry == null ? new SimpleMeterRegistry() : registry;
        Gauge.builder(ACCOUNTS_MISSING_SCOPES, this, VkTokenMetrics::missingScopesValue)
                .description("VK accounts with missing or lost publication scopes")
                .strongReference(true)
                .register(this.registry);
        Gauge.builder(PUBLICATIONS_WAITING_PERMISSIONS, this, VkTokenMetrics::waitingPermissionsValue)
                .description("Publications parked until VK permissions return")
                .strongReference(true)
                .register(this.registry);
    }

    public static VkTokenMetrics noop() {
        return new VkTokenMetrics(new SimpleMeterRegistry());
    }

    public MeterRegistry registry() {
        return registry;
    }

    public void bindGauges(LongSupplier missingScopesSupplier, LongSupplier waitingSupplier) {
        this.missingScopesSupplier = missingScopesSupplier;
        this.waitingSupplier = waitingSupplier;
    }

    public void recordRefresh(String strategy, String outcome, Duration duration) {
        String safeStrategy = sanitize(strategy, STRATEGIES, "unknown");
        String safeOutcome = sanitize(outcome, OUTCOMES, "failure");
        Counter.builder(REFRESH_TOTAL)
                .description("VK ID token refresh attempts")
                .tag("strategy", safeStrategy)
                .tag("outcome", safeOutcome)
                .register(registry)
                .increment();
        if (duration != null && !duration.isNegative()) {
            Timer.builder(REFRESH_DURATION)
                    .description("VK ID token refresh duration")
                    .tag("strategy", safeStrategy)
                    .register(registry)
                    .record(duration);
        }
    }

    public void recordFailure(String strategy, String reason) {
        Counter.builder(REFRESH_FAILURES_TOTAL)
                .description("VK ID token refresh failures")
                .tag("strategy", sanitize(strategy, STRATEGIES, "unknown"))
                .tag("reason", sanitize(reason, FAILURE_REASONS, "http"))
                .register(registry)
                .increment();
    }

    public void recordScopeLoss(String scope) {
        Counter.builder(SCOPE_LOSS_TOTAL)
                .description("VK ID scopes lost after a token refresh")
                .tag("scope", sanitize(scope, SCOPES, "other"))
                .register(registry)
                .increment();
    }

    public void recordScopeNarrowed(String outcome) {
        Counter.builder(SCOPE_NARROWED_TOTAL)
                .description("VK ID refresh responses with narrowed scopes (deferred, recovered, or final loss)")
                .tag("outcome", sanitize(outcome, NARROWED_OUTCOMES, "deferred"))
                .register(registry)
                .increment();
    }

    public void setAccountsMissingScopes(long value) {
        missingScopes.set(Math.max(0, value));
    }

    public void setPublicationsWaitingPermissions(long value) {
        waitingPermissions.set(Math.max(0, value));
    }

    /** True when no registered meter uses a high-cardinality identity label. */
    public boolean hasOnlyLowCardinalityLabels() {
        for (Meter meter : registry.getMeters()) {
            String name = meter.getId().getName();
            if (!name.startsWith("vk_")) {
                continue;
            }
            boolean forbidden = meter.getId().getTags().stream()
                    .anyMatch(tag -> FORBIDDEN_LABELS.contains(tag.getKey())
                            || looksLikeSecret(tag.getKey())
                            || looksLikeSecret(tag.getValue()));
            if (forbidden) {
                return false;
            }
        }
        return true;
    }

    private double missingScopesValue() {
        LongSupplier supplier = missingScopesSupplier;
        return supplier == null ? missingScopes.get() : safeCount(supplier);
    }

    private double waitingPermissionsValue() {
        LongSupplier supplier = waitingSupplier;
        return supplier == null ? waitingPermissions.get() : safeCount(supplier);
    }

    private static double safeCount(LongSupplier supplier) {
        try {
            return Math.max(0, supplier.getAsLong());
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static String sanitize(String raw, Set<String> allowed, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim();
        if (allowed.contains(trimmed)) {
            return trimmed;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (allowed.contains(upper)) {
            return upper;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (allowed.contains(lower)) {
            return lower;
        }
        return fallback;
    }

    private static boolean looksLikeSecret(String value) {
        if (value == null) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("token")
                || lower.contains("secret")
                || lower.contains("password")
                || lower.startsWith("vk1.")
                || lower.startsWith("vk2.");
    }
}
