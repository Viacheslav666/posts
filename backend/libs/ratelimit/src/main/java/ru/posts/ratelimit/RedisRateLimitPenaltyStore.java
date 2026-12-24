package ru.posts.ratelimit;

import io.lettuce.core.RedisClient;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Redis penalty store so flood-control blocks survive a publisher or ingest restart. Falls back to
 * memory when Redis is down.
 */
public final class RedisRateLimitPenaltyStore implements RateLimitPenaltyStore, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimitPenaltyStore.class);

    private final RedisClient redisClient;
    private final InMemoryRateLimitPenaltyStore fallback = new InMemoryRateLimitPenaltyStore();
    private volatile StatefulRedisConnection<String, String> connection;
    private volatile boolean redisDegraded;

    public RedisRateLimitPenaltyStore(RedisClient redisClient) {
        this.redisClient = redisClient;
    }

    @Override
    public void put(String key, Instant until) {
        if (key == null || until == null) {
            return;
        }
        fallback.put(key, until);
        Duration ttl = Duration.between(Instant.now(), until);
        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            commands().set(redisKey(key), Long.toString(until.toEpochMilli()), SetArgs.Builder.px(ttl.toMillis()));
            redisDegraded = false;
        } catch (RuntimeException ex) {
            degrade(ex);
        }
    }

    @Override
    public Instant get(String key) {
        if (key == null) {
            return null;
        }
        try {
            String raw = commands().get(redisKey(key));
            redisDegraded = false;
            if (raw == null || raw.isBlank()) {
                Instant local = fallback.get(key);
                return local;
            }
            Instant until = Instant.ofEpochMilli(Long.parseLong(raw));
            fallback.put(key, until);
            return until;
        } catch (RuntimeException ex) {
            degrade(ex);
            return fallback.get(key);
        }
    }

    @Override
    public void remove(String key, Instant expectedUntil) {
        fallback.remove(key, expectedUntil);
        if (key == null) {
            return;
        }
        try {
            commands().del(redisKey(key));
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
            log.warn("Redis penalty store unavailable, using in-memory fallback: {}", ex.toString());
            redisDegraded = true;
        }
    }

    static String redisKey(String key) {
        return "rl:penalty:" + key;
    }
}
