package ru.posts.api.tools;

/** VK API error raised by useful-tools calls. Codes 6, 9, 14 and 29 must pause the job. */
public class VkToolsVkException extends RuntimeException {

    public static final int TOO_MANY_REQUESTS = 6;
    public static final int FLOOD_CONTROL = 9;
    public static final int CAPTCHA_NEEDED = 14;
    public static final int RATE_LIMIT = 29;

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
        return errorCode != null
                && (errorCode == TOO_MANY_REQUESTS || errorCode == FLOOD_CONTROL || errorCode == RATE_LIMIT);
    }

    public boolean captchaNeeded() {
        return errorCode != null && errorCode == CAPTCHA_NEEDED;
    }
}
