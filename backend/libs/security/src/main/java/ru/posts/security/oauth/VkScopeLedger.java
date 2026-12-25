package ru.posts.security.oauth;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import ru.posts.persistence.entity.SocialAccountEntity;

/**
 * Applies a VK ID token {@code scope} field to the stored grant. Missing scopes are never copied
 * back from {@code requested_scopes} or from the previous grant.
 *
 * <ul>
 *   <li>A — explicit list keeps every previously known right
 *   <li>B — {@code scope} omitted: keep last known rights, {@code scopes_confirmed=false}
 *   <li>C — explicit list drops a required right such as {@code wall}
 *   <li>D — explicit list drops a media right such as {@code photos}; {@code wall} remains
 * </ul>
 */
public final class VkScopeLedger {

    public static final String ACTIVE = "ACTIVE";
    public static final String SCOPES_UNCONFIRMED = "SCOPES_UNCONFIRMED";
    public static final String PARTIAL_PERMISSIONS = "PARTIAL_PERMISSIONS";
    public static final String MISSING_REQUIRED_SCOPES = "MISSING_REQUIRED_SCOPES";
    public static final String REAUTH_REQUIRED = "REAUTH_REQUIRED";
    public static final String TEMPORARILY_BLOCKED = "TEMPORARILY_BLOCKED";

    public static final String WALL = "wall";
    public static final String PHOTOS = "photos";

    private VkScopeLedger() {}

    @SuppressWarnings("ArrayRecordComponent")
    public record Outcome(
            String scenario,
            boolean scopesConfirmed,
            String[] currentScopes,
            String[] lastKnownScopes,
            String[] lostScopes,
            String[] restoredScopes,
            String connectionState,
            boolean publishingPaused,
            boolean wallLost,
            boolean photosLost) {}

    /**
     * Refresh responses from VK ID {@code SDK_COMPATIBLE} often return only {@code vkid.personal_info}
     * or omit {@code wall}/{@code groups} without an explicit revocation. That list is unconfirmed:
     * keep the previously stored grant and do not pause publishing. Connect-time grants still use
     * {@link #apply}.
     */
    public static Outcome applyRefresh(SocialAccountEntity account, String[] returnedScopes, Instant now) {
        if (returnedScopes == null) {
            return apply(account, null, now);
        }
        String[] previous = previousGrant(account);
        String[] current = distinct(returnedScopes);
        if (isUnconfirmedRefreshGrant(previous, current)) {
            account.setScopes(previous);
            account.setLastKnownScopes(previous);
            account.setScopesConfirmed(false);
            if (!REAUTH_REQUIRED.equals(account.getConnectionState())
                    && !TEMPORARILY_BLOCKED.equals(account.getConnectionState())) {
                if (account.isPublishingPaused() && !contains(previous, WALL)) {
                    account.setConnectionState(MISSING_REQUIRED_SCOPES);
                } else {
                    account.setConnectionState(SCOPES_UNCONFIRMED);
                    if (contains(previous, WALL) || previous.length == 0) {
                        account.setPublishingPaused(false);
                    }
                }
            }
            return outcome("B", account, new String[0], false, false);
        }
        return apply(account, returnedScopes, now);
    }

    static boolean isUnconfirmedRefreshGrant(String[] previous, String[] returned) {
        String[] current = distinct(returned);
        if (onlyPersonalInfo(current)) {
            return previous != null && previous.length > 0 && !onlyPersonalInfo(previous);
        }
        boolean omittedWall = contains(previous, WALL) && !contains(current, WALL);
        boolean omittedGroups = contains(previous, "groups") && !contains(current, "groups");
        return omittedWall || omittedGroups;
    }

    private static boolean onlyPersonalInfo(String[] scopes) {
        String[] current = distinct(scopes);
        if (current.length == 0) {
            return false;
        }
        for (String scope : current) {
            if (!"vkid.personal_info".equalsIgnoreCase(scope)) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@code returnedScopes == null} means the provider omitted {@code scope}. An empty array is an
     * explicit empty grant.
     */
    public static Outcome apply(SocialAccountEntity account, String[] returnedScopes, Instant now) {
        String[] previous = previousGrant(account);
        if (returnedScopes == null) {
            account.setScopes(previous);
            account.setLastKnownScopes(previous);
            account.setScopesConfirmed(false);
            if (!REAUTH_REQUIRED.equals(account.getConnectionState())
                    && !TEMPORARILY_BLOCKED.equals(account.getConnectionState())) {
                if (account.isPublishingPaused() && !contains(previous, WALL)) {
                    account.setConnectionState(MISSING_REQUIRED_SCOPES);
                } else {
                    account.setConnectionState(SCOPES_UNCONFIRMED);
                    if (contains(previous, WALL) || previous.length == 0) {
                        account.setPublishingPaused(false);
                    }
                }
            }
            return outcome("B", account, new String[0], false, false);
        }

        String[] current = distinct(returnedScopes);
        String[] lost = difference(previous, current);
        String[] restored = difference(current, previous);
        account.setScopes(current);
        account.setLastKnownScopes(current);
        account.setScopesConfirmed(true);
        account.setLostScopes(lost);
        if (lost.length > 0 || restored.length > 0) {
            account.setLastScopeChangeAt(now);
        }

        boolean hadWall = contains(previous, WALL);
        boolean hasWall = contains(current, WALL);
        boolean photosLost = contains(previous, PHOTOS) && !contains(current, PHOTOS);
        boolean wallLost = hadWall && !hasWall;
        boolean mediaOrPublishLost = photosLost || lostMediaOrPublish(lost);

        String scenario;
        if (!hasWall) {
            scenario = "C";
            account.setConnectionState(MISSING_REQUIRED_SCOPES);
            account.setPublishingPaused(true);
        } else if (mediaOrPublishLost) {
            scenario = "D";
            account.setConnectionState(PARTIAL_PERMISSIONS);
            account.setPublishingPaused(false);
        } else {
            scenario = restored.length > 0 || !hadWall ? "A_RESTORED" : "A";
            account.setConnectionState(ACTIVE);
            account.setPublishingPaused(false);
            account.setLostScopes(new String[0]);
        }
        return outcome(scenario, account, restored, wallLost, photosLost);
    }

    public static boolean hasScope(String[] scopes, String scope) {
        return contains(scopes, scope);
    }

    public static String[] previousGrant(SocialAccountEntity account) {
        if (account == null) {
            return new String[0];
        }
        String[] lastKnown = account.getLastKnownScopes();
        if (lastKnown != null && lastKnown.length > 0) {
            return distinct(lastKnown);
        }
        return distinct(account.getScopes());
    }

    public static String[] distinct(String[] values) {
        List<String> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (values == null) {
            return new String[0];
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            String trimmed = value.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                result.add(trimmed);
            }
        }
        return result.toArray(String[]::new);
    }

    static String[] difference(String[] from, String[] against) {
        Set<String> keep = new LinkedHashSet<>();
        for (String value : distinct(against)) {
            keep.add(value.toLowerCase(Locale.ROOT));
        }
        List<String> lost = new ArrayList<>();
        for (String value : distinct(from)) {
            if (!keep.contains(value.toLowerCase(Locale.ROOT))) {
                lost.add(value);
            }
        }
        return lost.toArray(String[]::new);
    }

    private static boolean lostMediaOrPublish(String[] lost) {
        for (String scope : lost) {
            if (scope == null) {
                continue;
            }
            String normalized = scope.trim().toLowerCase(Locale.ROOT);
            if (normalized.equals("photos")
                    || normalized.equals("video")
                    || normalized.equals("docs")
                    || normalized.equals("stories")
                    || normalized.equals("groups")
                    || normalized.equals("wall")) {
                return true;
            }
        }
        return false;
    }

    static boolean contains(String[] values, String scope) {
        if (values == null || scope == null) {
            return false;
        }
        for (String value : values) {
            if (value != null && value.trim().equalsIgnoreCase(scope)) {
                return true;
            }
        }
        return false;
    }

    private static Outcome outcome(
            String scenario, SocialAccountEntity account, String[] restored, boolean wallLost, boolean photosLost) {
        return new Outcome(
                scenario,
                account.isScopesConfirmed(),
                copy(account.getScopes()),
                copy(account.getLastKnownScopes()),
                copy(account.getLostScopes()),
                restored == null ? new String[0] : restored,
                account.getConnectionState(),
                account.isPublishingPaused(),
                wallLost,
                photosLost);
    }

    private static String[] copy(String[] values) {
        return values == null ? new String[0] : values.clone();
    }
}
