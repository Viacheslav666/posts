package ru.posts.cover.ssrf;

public class CoverSsrfBlockedException extends RuntimeException {

    public CoverSsrfBlockedException(String message) {
        super(message);
    }

    public CoverSsrfBlockedException(String message, Throwable cause) {
        super(message, cause);
    }
}
