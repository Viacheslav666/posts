package ru.posts.api.ord.dadata;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Optional DaData credentials. Empty API key disables remote lookup. */
@ConfigurationProperties(prefix = "posts.dadata")
public class DadataProperties {

    /** Bound from POSTS_DADATA_API_KEY. Blank means manual input fallback. */
    private String apiKey = "";

    private String baseUrl = "https://suggestions.dadata.ru";

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://suggestions.dadata.ru" : baseUrl;
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }
}
