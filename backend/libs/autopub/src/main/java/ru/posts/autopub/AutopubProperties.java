package ru.posts.autopub;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.autopub")
public class AutopubProperties {

    private String kinopoiskApiKey = "";
    private String kinopoiskBaseUrl = "https://kinopoiskapiunofficial.tech";
    private String weatherBaseUrl = "https://api.open-meteo.com";
    private String weatherGeocodeUrl = "https://geocoding-api.open-meteo.com";
    private String horoscopeUrl = "https://ignio.com/r/export/utf/xml/daily/com.xml";
    private String vkBaseUrl = "https://api.vk.com";
    private String vkApiVersion = "5.199";
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 10000;
    private int maxBytes = 2 * 1024 * 1024;
    private List<String> allowedHosts = new ArrayList<>();

    public String getKinopoiskApiKey() {
        return kinopoiskApiKey;
    }

    public void setKinopoiskApiKey(String kinopoiskApiKey) {
        this.kinopoiskApiKey = kinopoiskApiKey == null ? "" : kinopoiskApiKey;
    }

    public String getKinopoiskBaseUrl() {
        return kinopoiskBaseUrl;
    }

    public void setKinopoiskBaseUrl(String kinopoiskBaseUrl) {
        this.kinopoiskBaseUrl = kinopoiskBaseUrl;
    }

    public String getWeatherBaseUrl() {
        return weatherBaseUrl;
    }

    public void setWeatherBaseUrl(String weatherBaseUrl) {
        this.weatherBaseUrl = weatherBaseUrl;
    }

    public String getWeatherGeocodeUrl() {
        return weatherGeocodeUrl;
    }

    public void setWeatherGeocodeUrl(String weatherGeocodeUrl) {
        this.weatherGeocodeUrl = weatherGeocodeUrl;
    }

    public String getHoroscopeUrl() {
        return horoscopeUrl;
    }

    public void setHoroscopeUrl(String horoscopeUrl) {
        this.horoscopeUrl = horoscopeUrl;
    }

    public String getVkBaseUrl() {
        return vkBaseUrl;
    }

    public void setVkBaseUrl(String vkBaseUrl) {
        this.vkBaseUrl = vkBaseUrl;
    }

    public String getVkApiVersion() {
        return vkApiVersion;
    }

    public void setVkApiVersion(String vkApiVersion) {
        this.vkApiVersion = vkApiVersion;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public int getMaxBytes() {
        return maxBytes;
    }

    public void setMaxBytes(int maxBytes) {
        this.maxBytes = maxBytes;
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? new ArrayList<>() : allowedHosts;
    }
}
