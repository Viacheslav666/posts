package ru.posts.cover.vk;

import java.time.Duration;

public class CoverVkException extends RuntimeException {

    private final Integer errorCode;
    private final Duration retryAfter;
    private final boolean rateLimited;

    public CoverVkException(String message, Integer errorCode, Duration retryAfter, boolean rateLimited) {
        super(message);
        this.errorCode = errorCode;
        this.retryAfter = retryAfter;
        this.rateLimited = rateLimited;
    }

    public Integer errorCode() {
        return errorCode;
    }

    public Duration retryAfter() {
        return retryAfter;
    }

    public boolean rateLimited() {
        return rateLimited;
    }

    public static Duration retryAfterFor(int code) {
        return switch (code) {
            case 6 -> Duration.ofSeconds(5);
            case 9 -> Duration.ofHours(1);
            case 29 -> Duration.ofMinutes(15);
            default -> null;
        };
    }
}
