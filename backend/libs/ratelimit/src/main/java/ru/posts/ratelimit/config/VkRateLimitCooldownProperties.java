package ru.posts.ratelimit.config;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** VK API #6 / #9 / #29 cooldown. Bound from {@code posts.ratelimit.vk-cooldown}. */
@ConfigurationProperties(prefix = "posts.ratelimit.vk-cooldown")
public class VkRateLimitCooldownProperties {

    /** First #29 pause. Consecutive #29 hits escalate up to {@link #rateLimitPauseMax}. */
    private Duration rateLimitPause = Duration.ofHours(1);

    private Duration rateLimitPauseMax = Duration.ofHours(4);

    /** VK error #9 Flood control. */
    private Duration floodPause = Duration.ofMinutes(15);

    /**
     * Repeated #6 may take a short pause. A single #6 keeps jittered backoff only ({@link
     * Duration#ZERO}).
     */
    private int tooManyRepeatThreshold = 8;

    private Duration tooManyRepeatPause = Duration.ofMinutes(2);

    /** Timezone used when the stored Russian reason includes a clock time. */
    private String timezone = "Europe/Moscow";

    public Duration getRateLimitPause() {
        return rateLimitPause == null ? Duration.ofHours(1) : rateLimitPause;
    }

    public void setRateLimitPause(Duration rateLimitPause) {
        this.rateLimitPause = rateLimitPause;
    }

    public Duration getRateLimitPauseMax() {
        return rateLimitPauseMax == null ? Duration.ofHours(4) : rateLimitPauseMax;
    }

    public void setRateLimitPauseMax(Duration rateLimitPauseMax) {
        this.rateLimitPauseMax = rateLimitPauseMax;
    }

    public Duration getFloodPause() {
        return floodPause == null ? Duration.ofMinutes(15) : floodPause;
    }

    public void setFloodPause(Duration floodPause) {
        this.floodPause = floodPause;
    }

    public int getTooManyRepeatThreshold() {
        return tooManyRepeatThreshold <= 0 ? 8 : tooManyRepeatThreshold;
    }

    public void setTooManyRepeatThreshold(int tooManyRepeatThreshold) {
        this.tooManyRepeatThreshold = tooManyRepeatThreshold;
    }

    public Duration getTooManyRepeatPause() {
        return tooManyRepeatPause == null ? Duration.ofMinutes(2) : tooManyRepeatPause;
    }

    public void setTooManyRepeatPause(Duration tooManyRepeatPause) {
        this.tooManyRepeatPause = tooManyRepeatPause;
    }

    public String getTimezone() {
        return timezone == null || timezone.isBlank() ? "Europe/Moscow" : timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public ZoneId zoneId() {
        try {
            return ZoneId.of(getTimezone());
        } catch (RuntimeException ex) {
            return ZoneId.of("Europe/Moscow");
        }
    }
}
