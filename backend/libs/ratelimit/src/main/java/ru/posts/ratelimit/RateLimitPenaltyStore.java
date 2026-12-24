package ru.posts.ratelimit;

import java.time.Instant;

/** Durable flood-control penalties. Redis is the production store; memory is the fallback. */
public interface RateLimitPenaltyStore {

    void put(String key, Instant until);

    Instant get(String key);

    void remove(String key, Instant expectedUntil);
}
