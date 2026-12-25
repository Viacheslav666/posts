package ru.posts.autopub.http;

public class AutopubHttpException extends RuntimeException {

    public AutopubHttpException(String message) {
        super(message);
    }

    public AutopubHttpException(String message, Throwable cause) {
        super(message, cause);
    }
}
