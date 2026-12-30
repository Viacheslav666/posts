package ru.posts.publisher.media;

import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.posts.social.api.SocialLiveApiGuard;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Prevents a production publisher from starting without real media storage. Some production
 * deployments run without an active Spring profile, so the selected network's API host is also
 * treated as a production marker.
 */
@Component
class PublisherStorageStartupValidator {

    private final Environment env;
    private final PublisherS3Properties s3;
    private final ObjectProvider<S3Client> s3Client;

    PublisherStorageStartupValidator(Environment env, PublisherS3Properties s3, ObjectProvider<S3Client> s3Client) {
        this.env = env;
        this.s3 = s3;
        this.s3Client = s3Client;
    }

    @PostConstruct
    void validate() {
        if (!storageRequired()) {
            return;
        }
        List<String> problems = new ArrayList<>();
        if (!s3.isEnabled()) {
            problems.add("POSTS_S3_ENABLED must be true");
        }
        if (blank(s3.getEndpoint())) {
            problems.add("POSTS_S3_ENDPOINT is missing");
        } else if (!validEndpoint(s3.getEndpoint())) {
            problems.add("POSTS_S3_ENDPOINT must be an absolute http(s) URL");
        }
        if (blank(s3.getRegion())) {
            problems.add("POSTS_S3_REGION is missing");
        }
        if (blank(s3.getBucket())) {
            problems.add("POSTS_S3_BUCKET is missing");
        }
        if (blank(s3.getAccessKey())) {
            problems.add("POSTS_S3_ACCESS_KEY is missing");
        }
        if (blank(s3.getSecretKey())) {
            problems.add("POSTS_S3_SECRET_KEY is missing");
        }
        if (problems.isEmpty() && s3Client.getIfAvailable() == null) {
            problems.add("S3 client is not available");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "media_storage_unconfigured: publisher cannot start without S3 media storage: "
                            + String.join("; ", problems)
                            + ". Configure S3 for this publisher and restart it.");
        }
    }

    private boolean storageRequired() {
        if (Boolean.TRUE.equals(env.getProperty("posts.media.require-storage", Boolean.class, false))) {
            return true;
        }
        for (String profile : env.getActiveProfiles()) {
            String p = profile.trim().toLowerCase(Locale.ROOT);
            if (p.equals("prod") || p.equals("production")) {
                return true;
            }
        }
        String network = normalize(env.getProperty("posts.publisher.network", "tg"));
        return switch (network) {
            case "vk" -> live("vk", "https://api.vk.com");
            case "ok" -> live("ok", "https://api.ok.ru");
            case "max" -> live("max", "https://platform-api2.max.ru");
            case "tg" -> live("telegram", "http://localhost:8090");
            default -> false;
        };
    }

    private boolean live(String network, String fallback) {
        String url = env.getProperty("posts.social." + network + ".base-url");
        if (blank(url)) {
            url = fallback;
        }
        url = url.trim();
        try {
            URI uri = URI.create(url.contains("://") ? url : "https://" + url);
            String host = uri.getHost();
            if (host != null) {
                host = host.toLowerCase(Locale.ROOT);
                while (host.endsWith(".")) {
                    host = host.substring(0, host.length() - 1);
                }
                return host.equals("platform-api.max.ru")
                        || host.endsWith(".platform-api.max.ru")
                        || SocialLiveApiGuard.isForbiddenProductionHost("https://" + bracket(host));
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to the shared guard.
        }
        return SocialLiveApiGuard.isForbiddenProductionHost(url);
    }

    private static String bracket(String host) {
        return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    private static boolean validEndpoint(String endpoint) {
        try {
            URI uri = URI.create(endpoint);
            String scheme = uri.getScheme();
            return scheme != null
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
