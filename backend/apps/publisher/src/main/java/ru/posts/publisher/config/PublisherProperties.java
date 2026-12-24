package ru.posts.publisher.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "posts.publisher")
public class PublisherProperties {

    private String network = "tg";
    private String podName = "publisher-local";
    private Duration claimLockTtl = Duration.ofMinutes(5);
    private int prefetch = 50;
    private int maxAttempts = 8;
    private Duration maxAgeAfterRunAt = Duration.ofHours(12);
    private final Vk vk = new Vk();

    public String network() {
        return network;
    }

    public void setNetwork(String network) {
        this.network = network;
    }

    public String podName() {
        return podName;
    }

    public void setPodName(String podName) {
        this.podName = podName;
    }

    public Duration claimLockTtl() {
        return claimLockTtl;
    }

    public void setClaimLockTtl(Duration claimLockTtl) {
        this.claimLockTtl = claimLockTtl;
    }

    public int prefetch() {
        return prefetch;
    }

    public void setPrefetch(int prefetch) {
        this.prefetch = prefetch;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Duration maxAgeAfterRunAt() {
        return maxAgeAfterRunAt;
    }

    public void setMaxAgeAfterRunAt(Duration maxAgeAfterRunAt) {
        this.maxAgeAfterRunAt = maxAgeAfterRunAt;
    }

    public Vk getVk() {
        return vk;
    }

    public Vk vk() {
        return vk;
    }

    public static final class Vk {
        private Duration minIntervalBetweenGroups = Duration.ZERO;
        private int dailyWallPostLimit = 0;

        public Duration minIntervalBetweenGroups() {
            return minIntervalBetweenGroups;
        }

        public Duration getMinIntervalBetweenGroups() {
            return minIntervalBetweenGroups;
        }

        public void setMinIntervalBetweenGroups(Duration minIntervalBetweenGroups) {
            this.minIntervalBetweenGroups = minIntervalBetweenGroups;
        }

        public int dailyWallPostLimit() {
            return dailyWallPostLimit;
        }

        public int getDailyWallPostLimit() {
            return dailyWallPostLimit;
        }

        public void setDailyWallPostLimit(int dailyWallPostLimit) {
            this.dailyWallPostLimit = dailyWallPostLimit;
        }
    }
}
