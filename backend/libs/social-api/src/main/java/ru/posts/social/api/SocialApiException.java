package ru.posts.social.api;

import java.time.Duration;
import java.util.Optional;

/** Checked-style runtime exception carrying {@link ErrorClass} and optional retry-after. */
public class SocialApiException extends RuntimeException {

    private final ErrorClass errorClass;
    private final Duration retryAfter;
    private final Integer httpStatus;
    /** Provider error code (VK {@code error_code}), when the call returned one. */
    private final String providerCode;
    /** Provider method name, for example {@code photos.getWallUploadServer}. */
    private final String method;
    /** Provider subcode (VK {@code error_subcode}), when present. */
    private final String providerSubcode;
    /** Stable reason stored on the publication, for example {@code missing_scope:photos}. */
    private final String reasonCode;
    /** social_accounts.token_version at the time of the call, when known. */
    private final Integer tokenVersion;

    public SocialApiException(ErrorClass errorClass, String message) {
        this(errorClass, message, null, null, null);
    }

    public SocialApiException(ErrorClass errorClass, String message, Integer httpStatus) {
        this(errorClass, message, httpStatus, null, null);
    }

    public SocialApiException(
            ErrorClass errorClass, String message, Integer httpStatus, Duration retryAfter, Throwable cause) {
        this(errorClass, message, httpStatus, retryAfter, cause, null);
    }

    public SocialApiException(
            ErrorClass errorClass,
            String message,
            Integer httpStatus,
            Duration retryAfter,
            Throwable cause,
            String providerCode) {
        this(errorClass, message, httpStatus, retryAfter, cause, providerCode, null, null, null);
    }

    public SocialApiException(
            ErrorClass errorClass,
            String message,
            Integer httpStatus,
            Duration retryAfter,
            Throwable cause,
            String providerCode,
            String method,
            String providerSubcode,
            String reasonCode) {
        this(
                errorClass,
                message,
                httpStatus,
                retryAfter,
                cause,
                providerCode,
                method,
                providerSubcode,
                reasonCode,
                null);
    }

    public SocialApiException(
            ErrorClass errorClass,
            String message,
            Integer httpStatus,
            Duration retryAfter,
            Throwable cause,
            String providerCode,
            String method,
            String providerSubcode,
            String reasonCode,
            Integer tokenVersion) {
        super(message, cause);
        this.errorClass = errorClass;
        this.httpStatus = httpStatus;
        this.retryAfter = retryAfter;
        this.providerCode = providerCode;
        this.method = method;
        this.providerSubcode = providerSubcode;
        this.reasonCode = reasonCode;
        this.tokenVersion = tokenVersion;
    }

    public ErrorClass errorClass() {
        return errorClass;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }

    public Optional<Integer> httpStatus() {
        return Optional.ofNullable(httpStatus);
    }

    public Optional<String> providerCode() {
        return Optional.ofNullable(providerCode);
    }

    public Optional<String> method() {
        return Optional.ofNullable(method);
    }

    public Optional<String> providerSubcode() {
        return Optional.ofNullable(providerSubcode);
    }

    public Optional<String> reasonCode() {
        return Optional.ofNullable(reasonCode);
    }

    public Optional<Integer> tokenVersion() {
        return Optional.ofNullable(tokenVersion);
    }
}
