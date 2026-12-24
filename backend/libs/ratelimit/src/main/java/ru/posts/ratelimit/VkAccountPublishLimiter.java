package ru.posts.ratelimit;

import io.lettuce.core.RedisClient;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Smooths VK publications of one user token: optional pause between groups and a daily {@code
 * wall.post} counter. A daily limit of {@code 0} disables the cap so ordinary posting is unchanged.
 */
public final class VkAccountPublishLimiter implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(VkAccountPublishLimiter.class);

    private final RedisClient redisClient;
    private final Duration minInterval;
    private final int dailyWallPostLimit;
    private final Map<String, Instant> localPace = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> localDaily = new ConcurrentHashMap<>();
    private volatile StatefulRedisConnection<String, String> connection;
    private volatile boolean redisDegraded;

    public VkAccountPublishLimiter(RedisClient redisClient, Duration minInterval, int dailyWallPostLimit) {
        this.redisClient = redisClient;
        this.minInterval = minInterval == null || minInterval.isNegative() ? Duration.ZERO : minInterval;
        this.dailyWallPostLimit = Math.max(0, dailyWallPostLimit);
    }

    public RateLimitDecision tryAcquire(String socialAccountId) {
        String account = socialAccountId == null || socialAccountId.isBlank() ? "vk-unscoped" : socialAccountId;
        Instant now = Instant.now();
        if (dailyWallPostLimit > 0) {
            int used = dailyCount(account, now);
            if (used >= dailyWallPostLimit) {
                Instant nextDay = LocalDate.ofInstant(now, ZoneOffset.UTC)
                        .plusDays(1)
                        .atStartOfDay()
                        .toInstant(ZoneOffset.UTC);
                Duration wait = Duration.between(now, nextDay);
                if (wait.isNegative() || wait.isZero()) {
                    wait = Duration.ofMinutes(1);
                }
                return RateLimitDecision.deny(wait);
            }
        }
        if (!minInterval.isZero()) {
            Instant last = lastPublishAt(account);
            if (last != null) {
                Instant readyAt = last.plus(minInterval);
                if (readyAt.isAfter(now)) {
                    return RateLimitDecision.deny(Duration.between(now, readyAt));
                }
            }
            rememberPublishAt(account, now);
        }
        return RateLimitDecision.allow();
    }

    public void recordWallPost(String socialAccountId) {
        if (dailyWallPostLimit <= 0) {
            return;
        }
        String account = socialAccountId == null || socialAccountId.isBlank() ? "vk-unscoped" : socialAccountId;
        String key = dailyKey(account, Instant.now());
        localDaily.computeIfAbsent(key, ignored -> new AtomicInteger()).incrementAndGet();
        if (redisClient == null) {
            return;
        }
        try {
            RedisCommands<String, String> redis = commands();
            redis.incr(key);
            redis.expire(key, Duration.ofDays(2).toSeconds());
            redisDegraded = false;
        } catch (RuntimeException ex) {
            degrade(ex);
        }
    }

    @Override
    public void close() {
        StatefulRedisConnection<String, String> open = connection;
        if (open != null) {
            open.close();
        }
    }

    private int dailyCount(String account, Instant now) {
        String key = dailyKey(account, now);
        if (redisClient != null) {
            try {
                String raw = commands().get(key);
                redisDegraded = false;
                if (raw != null && !raw.isBlank()) {
                    return Integer.parseInt(raw);
                }
                return 0;
            } catch (RuntimeException ex) {
                degrade(ex);
            }
        }
        AtomicInteger local = localDaily.get(key);
        return local == null ? 0 : local.get();
    }

    private Instant lastPublishAt(String account) {
        if (redisClient != null) {
            try {
                String raw = commands().get(paceKey(account));
                redisDegraded = false;
                if (raw != null && !raw.isBlank()) {
                    return Instant.ofEpochMilli(Long.parseLong(raw));
                }
            } catch (RuntimeException ex) {
                degrade(ex);
            }
        }
        return localPace.get(account);
    }

    private void rememberPublishAt(String account, Instant now) {
        localPace.put(account, now);
        if (redisClient == null) {
            return;
        }
        try {
            long ttlMs = Math.max(minInterval.toMillis() * 4, 60_000L);
            commands().set(paceKey(account), Long.toString(now.toEpochMilli()), SetArgs.Builder.px(ttlMs));
            redisDegraded = false;
        } catch (RuntimeException ex) {
            degrade(ex);
        }
    }

    private RedisCommands<String, String> commands() {
        StatefulRedisConnection<String, String> open = connection;
        if (open == null || !open.isOpen()) {
            synchronized (this) {
                if (connection == null || !connection.isOpen()) {
                    connection = redisClient.connect();
                }
                open = connection;
            }
        }
        return open.sync();
    }

    private void degrade(RuntimeException ex) {
        if (!redisDegraded) {
            log.warn("Redis VK publish limiter unavailable, using in-memory fallback: {}", ex.toString());
            redisDegraded = true;
        }
    }

    static String dailyKey(String account, Instant now) {
        return "rl:vk:wallpost:" + account + ":" + LocalDate.ofInstant(now, ZoneOffset.UTC);
    }

    static String paceKey(String account) {
        return "rl:vk:pace:" + account;
    }
}
