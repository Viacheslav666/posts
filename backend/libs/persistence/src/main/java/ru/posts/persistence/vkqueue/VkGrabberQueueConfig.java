package ru.posts.persistence.vkqueue;

import java.time.Duration;

/**
 * Product rules and constants for the VK grabber safe scheduling queue (PR-1).
 *
 * <p>Applies ONLY to VK wall posts created by grabbers ({@code source_type IN ('grabber', 'rss')},
 * excluding stories). Manual posts, other networks, and VK stories stay outside this queue.
 */
public final class VkGrabberQueueConfig {

    public static final int MIN_GAP_SECONDS = 180;
    public static final int MAX_GAP_SECONDS = 300;
    public static final int DEFAULT_DAILY_LIMIT = 400;
    public static final int MIN_DAILY_LIMIT = 1;
    public static final int MAX_DAILY_LIMIT = 2000;
    public static final Duration SLIDING_WINDOW = Duration.ofHours(24);
    public static final Duration DEFAULT_FRESHNESS = Duration.ofHours(24);
    public static final Duration CANCELLED_HIDE_AFTER = Duration.ofHours(24);
    public static final String DEFAULT_TIMEZONE = "Europe/Samara";

    /** Error / shift reason codes (distinct from waiting_permissions). */
    public static final String REASON_WAITING_SLOT = "waiting_slot";

    public static final String REASON_GAP_WAIT = "vk_grabber_gap_wait";
    public static final String REASON_DAILY_CAP = "vk_grabber_daily_cap_24h";
    public static final String REASON_ACCOUNT_PAUSED = "vk_grabber_account_paused";
    public static final String REASON_IN_FLIGHT_BUSY = "vk_grabber_in_flight_busy";
    public static final String REASON_UNKNOWN_OUTCOME = "vk_grabber_unknown_outcome";
    public static final String ERROR_GRABBER_EXPIRED = "grabber_expired";
    public static final String ERROR_UNKNOWN_OUTCOME_STUCK = "vk_grabber_unknown_outcome_stuck";
    public static final Duration DEFAULT_UNKNOWN_OUTCOME_STUCK_THRESHOLD = Duration.ofMinutes(15);

    /**
     * SQL predicate (using publication alias {@code p} and post alias {@code po}) that excludes
     * cancelled grabber posts whose 24-hour visibility grace period has elapsed. Manual posts are
     * never hidden.
     */
    public static final String VISIBLE_IN_LIST_SQL =
            "NOT (p.state = 'cancelled' AND po.source_type IN ('grabber', 'rss')"
                    + " AND p.safe_queue_expired_hidden_at IS NOT NULL"
                    + " AND p.safe_queue_expired_hidden_at <= :now)";

    private VkGrabberQueueConfig() {}

    public static boolean isGrabberSource(String sourceType) {
        return "grabber".equals(sourceType) || "rss".equals(sourceType);
    }

    public static boolean isGrabberVkWall(String network, String contentKind, String sourceType) {
        return "vk".equals(network) && !"story".equals(contentKind) && isGrabberSource(sourceType);
    }

    public static String russianReason(String reasonCode) {
        if (reasonCode == null) {
            return "Ожидание слота безопасной очереди VK.";
        }
        return switch (reasonCode) {
            case REASON_WAITING_SLOT -> "Ожидание запланированного слота безопасной очереди VK.";
            case REASON_GAP_WAIT -> "Соблюдение минимального интервала 3-5 минут между постами граббера VK.";
            case REASON_DAILY_CAP -> "Достигнут суточный лимит публикаций граббера VK за 24 часа, перенос в следующий свободный слот.";
            case REASON_ACCOUNT_PAUSED -> "Аккаунт VK временно на паузе, публикация граббера перенесена.";
            case REASON_IN_FLIGHT_BUSY -> "По этому аккаунту VK уже выполняется публикация граббера, ожидание завершения.";
            case REASON_UNKNOWN_OUTCOME -> "Предыдущая попытка публикации граббера VK требует проверки перед повторной отправкой.";
            case ERROR_GRABBER_EXPIRED -> "Истёк срок актуальности грабберного поста в очереди.";
            case ERROR_UNKNOWN_OUTCOME_STUCK -> "Публикация граббера VK требует проверки: ответ VK не подтверждён, повторная отправка заблокирована.";
            default -> "Ожидание слота безопасной очереди VK.";
        };
    }
}
