package ru.posts.security.oauth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * VK channel-connect settings shared by api, publisher, and ingest. Independent from Telegram / OK / Max base URLs.
 */
@ConfigurationProperties(prefix = "posts.channels")
public class VkChannelConnectProperties {

    private String socialBaseUrl = "http://127.0.0.1:8090";
    private String vkAuthorizationUri;
    private String vkTokenUri;
    private String vkClientId = "local-vk-channels";
    private String vkScopes;
    private String vkRedirectUri;
    /**
     * {@code POSTS_VK_REFRESH_STRATEGY}. Blank keeps {@link VkRefreshStrategy#LEGACY} so production
     * refresh still sends {@code wall} and {@code groups}. {@code SDK_COMPATIBLE} also sends those
     * scopes. {@code NO_SCOPE} is diagnostic only.
     */
    private String vkRefreshStrategy;

    public String socialBaseUrl() {
        return socialBaseUrl;
    }

    public void setSocialBaseUrl(String socialBaseUrl) {
        this.socialBaseUrl = socialBaseUrl;
    }

    public String vkAuthorizationUri() {
        return vkAuthorizationUri == null || vkAuthorizationUri.isBlank()
                ? trim(socialBaseUrl) + "/oauth/vk/authorize"
                : vkAuthorizationUri;
    }

    public void setVkAuthorizationUri(String vkAuthorizationUri) {
        this.vkAuthorizationUri = vkAuthorizationUri;
    }

    public String vkTokenUri() {
        return vkTokenUri == null || vkTokenUri.isBlank() ? trim(socialBaseUrl) + "/oauth/vk/token" : vkTokenUri;
    }

    public void setVkTokenUri(String vkTokenUri) {
        this.vkTokenUri = vkTokenUri;
    }

    public String vkClientId() {
        return vkClientId;
    }

    public void setVkClientId(String vkClientId) {
        this.vkClientId = vkClientId;
    }

    /**
     * Channel scopes sent on connect and on VK ID refresh. Blank means the default:
     * {@code groups wall photos video docs} in VK ID mode and {@code groups wall photos video docs offline}
     * otherwise. Extra rights
     * such as {@code friends} or {@code offline} in VK ID mode are dropped.
     */
    public String vkScopes() {
        return resolveVkScopes(vkScopes, vkIdMode());
    }

    public void setVkScopes(String vkScopes) {
        this.vkScopes = vkScopes;
    }

    public static String resolveVkScopes(String configured, boolean vkIdMode) {
        return VkChannelScopes.resolve(configured, vkIdMode);
    }

    public String vkRedirectUri() {
        return vkRedirectUri;
    }

    public void setVkRedirectUri(String vkRedirectUri) {
        this.vkRedirectUri = vkRedirectUri;
    }

    public String vkRefreshStrategy() {
        return vkRefreshStrategy;
    }

    public void setVkRefreshStrategy(String vkRefreshStrategy) {
        this.vkRefreshStrategy = vkRefreshStrategy;
    }

    public VkRefreshStrategy refreshStrategy() {
        return VkRefreshStrategy.parse(vkRefreshStrategy);
    }

    public boolean vkIdMode() {
        String tokenUri = vkTokenUri();
        String authUri = vkAuthorizationUri();
        return tokenUri.contains("oauth2/auth") || tokenUri.contains("id.vk.ru") || authUri.contains("id.vk.ru");
    }

    private static String trim(String url) {
        if (url == null || url.isBlank()) {
            return "http://127.0.0.1:8090";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
