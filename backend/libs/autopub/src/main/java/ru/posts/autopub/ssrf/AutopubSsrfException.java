package ru.posts.autopub.ssrf;

public class AutopubSsrfException extends RuntimeException {

    public AutopubSsrfException(String message) {
        super(message);
    }

    public AutopubSsrfException(String message, Throwable cause) {
        super(message, cause);
    }
}
