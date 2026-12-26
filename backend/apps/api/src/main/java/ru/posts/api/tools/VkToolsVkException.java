package ru.posts.api.tools;

/** VK API error raised by useful-tools calls. Codes 6, 9, 14 and 29 must pause the job. */
public class VkToolsVkException extends RuntimeException {

    public static final int TOO_MANY_REQUESTS = 6;
    public static final int FLOOD_CONTROL = 9;
    public static final int CAPTCHA_NEEDED = 14;
    public static final int RATE_LIMIT_REACHED = 29;

    private final Integer errorCode;
    private final String method;

    public VkToolsVkException(Integer errorCode, String method, String message) {
        super(message);
        this.errorCode = errorCode;
        this.method = method;
    }

    public Integer getErrorCode() {
        return errorCode;
    }

    public String getMethod() {
        return method;
    }

    public boolean tooManyRequests() {
        return errorCode != null && errorCode == TOO_MANY_REQUESTS;
    }

    public boolean floodControl() {
        return errorCode != null && errorCode == FLOOD_CONTROL;
    }

    public boolean captchaNeeded() {
        return errorCode != null && errorCode == CAPTCHA_NEEDED;
    }

    public boolean rateLimitReached() {
        return errorCode != null && errorCode == RATE_LIMIT_REACHED;
    }

    /** Captcha, flood or method quota: stop the current launch instead of retrying. */
    public boolean shouldStopJob() {
        return captchaNeeded() || floodControl() || rateLimitReached() || tooManyRequests();
    }
}
