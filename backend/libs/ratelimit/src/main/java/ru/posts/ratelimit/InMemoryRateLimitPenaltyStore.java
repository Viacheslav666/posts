package ru.posts.ratelimit;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/** Process-local penalty store used when Redis is unavailable. */
public final class InMemoryRateLimitPenaltyStore implements RateLimitPenaltyStore {

    private final ConcurrentHashMap<String, Instant> penalties = new ConcurrentHashMap<>();

    @Override
    public void put(String key, Instant until) {
        if (key == null || until == null) {
            return;
        }
        penalties.merge(key, until, (left, right) -> left.isAfter(right) ? left : right);
    }

    @Override
    public Instant get(String key) {
        return key == null ? null : penalties.get(key);
    }

    @Override
    public void remove(String key, Instant expectedUntil) {
        if (key == null) {
            return;
        }
        if (expectedUntil == null) {
            penalties.remove(key);
            return;
        }
        penalties.remove(key, expectedUntil);
    }
}
