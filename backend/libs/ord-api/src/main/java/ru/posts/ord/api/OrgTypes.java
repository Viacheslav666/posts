package ru.posts.ord.api;

import java.util.Locale;
import java.util.Set;

/** ORD counterparty organization types, including self-employed (VK ORD physical mapping). */
public final class OrgTypes {

    public static final String PHYSICAL = "physical";
    public static final String IP = "ip";
    public static final String JURIDICAL = "juridical";
    public static final String SELF_EMPLOYED = "self_employed";
    public static final String FOREIGN_PHYSICAL = "foreign_physical";
    public static final String FOREIGN_JURIDICAL = "foreign_juridical";

    public static final Set<String> ALL =
            Set.of(PHYSICAL, IP, JURIDICAL, SELF_EMPLOYED, FOREIGN_PHYSICAL, FOREIGN_JURIDICAL);

    private OrgTypes() {}

    public static boolean isSupported(String orgType) {
        return orgType != null && ALL.contains(orgType.trim());
    }

    public static boolean isPhysicalLike(String orgType) {
        if (orgType == null) {
            return false;
        }
        String value = orgType.trim();
        return PHYSICAL.equals(value) || IP.equals(value) || SELF_EMPLOYED.equals(value);
    }

    /** VK ORD person type: self-employed is registered as physical. */
    public static String toVkOrd(String orgType) {
        if (orgType == null || orgType.isBlank()) {
            return JURIDICAL;
        }
        String value = orgType.trim().toLowerCase(Locale.ROOT);
        if (SELF_EMPLOYED.equals(value)) {
            return PHYSICAL;
        }
        return value;
    }

    /** Yandex ORD person type. */
    public static String toYandexOrd(String orgType) {
        if (orgType == null || orgType.isBlank()) {
            return "ul";
        }
        return switch (orgType.trim().toLowerCase(Locale.ROOT)) {
            case PHYSICAL, SELF_EMPLOYED, "fl" -> "fl";
            case IP -> "ip";
            case JURIDICAL, "ul" -> "ul";
            case FOREIGN_PHYSICAL, "ffl" -> "ffl";
            case FOREIGN_JURIDICAL, "ful" -> "ful";
            default -> orgType;
        };
    }
}
