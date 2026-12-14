package ru.posts.social.api;

/**
 * One permit before a provider API method call. Upload POSTs to media servers are not method calls
 * and must not go through this gate.
 */
@FunctionalInterface
public interface ApiCallThrottle {

    ApiCallThrottle NONE = (ctx, method) -> {};

    /**
     * @throws SocialApiException with {@link ErrorClass#RATE_LIMITED} when the permit is not available
     */
    void beforeMethod(ChannelContext ctx, String method);
}
