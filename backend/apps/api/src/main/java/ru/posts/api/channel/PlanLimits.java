package ru.posts.api.channel;

import java.util.LinkedHashMap;
import java.util.Map;

/** Tariff helpers: grabber quota follows the group/channel cap, including custom plan limits. */
public final class PlanLimits {

    private PlanLimits() {}

    /**
     * Returns a copy of {@code limits} with {@code grabber_rules} set to {@code channels} when the
     * channel cap is a number. Other keys stay unchanged.
     */
    public static Map<String, Object> alignGrabberRules(Map<String, Object> limits) {
        if (limits == null || limits.isEmpty()) {
            return limits == null ? Map.of() : limits;
        }
        Object channels = limits.get("channels");
        if (!(channels instanceof Number number)) {
            return limits;
        }
        int channelLimit = number.intValue();
        Object grabberRules = limits.get("grabber_rules");
        if (grabberRules instanceof Number existing && existing.intValue() == channelLimit) {
            return limits;
        }
        Map<String, Object> aligned = new LinkedHashMap<>(limits);
        aligned.put("grabber_rules", channelLimit);
        return aligned;
    }
}
