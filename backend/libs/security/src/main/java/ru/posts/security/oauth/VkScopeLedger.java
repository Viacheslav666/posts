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
 *   <li>C — explicit list drops a required right such as {@code wall} or {@code groups}
 *   <li>D — explicit list drops a media right such as {@code photos}; {@code wall} and {@code groups} remain
 *   <li>NARROWED_RETRYING — refresh returned a narrowed explicit scope list; new token pair and
 *       actual granted scopes are persisted, lost scopes are recorded truthfully, and publishing is
 *       temporarily paused while automatic retries run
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
    public static final String GROUPS = "groups";
    public static final String PHOTOS = "photos";
    public static final String VIDEO = "video";
    public static final String DOCS = "docs";

    private static final Set<String> GUARDED_REFRESH_SCOPES = Set.of(WALL, GROUPS, PHOTOS, VIDEO, DOCS);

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
     * Applies an explicit or omitted refresh {@code scope} response truthfully. An omitted
     * {@code scope} ({@code null}) is treated as unconfirmed (scenario B). An explicit narrowed
     * list (such as {@code vkid.personal_info} alone or missing {@code wall}/{@code groups}) is
     * never masked as {@code null}; its lost scopes are recorded truthfully.
     */
    public static Outcome applyRefresh(SocialAccountEntity account, String[] returnedScopes, Instant now) {
        if (returnedScopes == null) {
            return apply(account, null, now);
        }
        return apply(account, returnedScopes, now);
    }

    /**
     * Records a narrowed refresh response after persisting the new token pair. Actual granted scopes
     * and truthful {@code lost_scopes} are stored, {@code last_known_scopes} keeps the pre-narrowing
     * grant so retries keep detecting narrowing, and publishing is temporarily paused until a retry
     * restores full scopes or retries are exhausted.
     */
    public static Outcome applyNarrowedRetrying(
            SocialAccountEntity account, String[] returnedScopes, String connectionReason, Instant now) {
        String[] previous = previousGrant(account);
        String[] current = distinct(returnedScopes);
        String[] lost = difference(previous, current);
        account.setScopes(current);
        account.setLastKnownScopes(previous);
        account.setScopesConfirmed(true);
        account.setLostScopes(lost);
        if (lost.length > 0) {
            account.setLastScopeChangeAt(now);
        }
        account.setConnectionState(TEMPORARILY_BLOCKED);
        account.setConnectionReason(connectionReason);
        account.setPublishingPaused(true);
        boolean wallLost = contains(previous, WALL) && !contains(current, WALL);
        boolean photosLost = contains(previous, PHOTOS) && !contains(current, PHOTOS);
        return outcome("NARROWED_RETRYING", account, new String[0], wallLost, photosLost);
    }

    /**
     * True when a refresh response explicitly returned a {@code scope} list that drops any
     * previously held publishing or media scope ({@code groups}, {@code wall}, {@code photos},
     * {@code video}, {@code docs}) or collapses to {@code vkid.personal_info} only.
     *
     * <p>An omitted {@code scope} ({@code returned == null}) is not an explicit narrowing.
     */
    public static boolean isNarrowedRefreshGrant(String[] previous, String[] returned) {
        if (returned == null) {
            return false;
        }
        String[] prev = distinct(previous);
        if (prev.length == 0) {
            return false;
        }
        String[] current = distinct(returned);
        if (onlyPersonalInfo(current) && !onlyPersonalInfo(prev)) {
            return true;
        }
        String[] lost = difference(prev, current);
        for (String scope : lost) {
            if (scope != null && GUARDED_REFRESH_SCOPES.contains(scope.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    static boolean isUnconfirmedRefreshGrant(String[] previous, String[] returned) {
        return isNarrowedRefreshGrant(previous, returned);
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
                if (account.isPublishingPaused()) {
                    account.setConnectionState(MISSING_REQUIRED_SCOPES);
                } else {
                    account.setConnectionState(SCOPES_UNCONFIRMED);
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
        boolean hadGroups = contains(previous, GROUPS);
        boolean hasGroups = contains(current, GROUPS);
        boolean groupsLost = hadGroups && !hasGroups;
        boolean photosLost = contains(previous, PHOTOS) && !contains(current, PHOTOS);
        boolean wallLost = hadWall && !hasWall;
        boolean mediaOrPublishLost = photosLost || lostMediaOrPublish(lost);

        String scenario;
        if (!hasWall || groupsLost) {
            scenario = "C";
            if (!REAUTH_REQUIRED.equals(account.getConnectionState())) {
                account.setConnectionState(MISSING_REQUIRED_SCOPES);
            }
            account.setPublishingPaused(true);
        } else if (mediaOrPublishLost) {
            scenario = "D";
            if (!REAUTH_REQUIRED.equals(account.getConnectionState())) {
                account.setConnectionState(PARTIAL_PERMISSIONS);
            }
            account.setPublishingPaused(false);
        } else {
            scenario = restored.length > 0 || !hadWall ? "A_RESTORED" : "A";
            account.setConnectionState(ACTIVE);
            account.setConnectionReason(null);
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
            if (normalized.equals(PHOTOS)
                    || normalized.equals(VIDEO)
                    || normalized.equals(DOCS)
                    || normalized.equals("stories")
                    || normalized.equals(GROUPS)
                    || normalized.equals(WALL)) {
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
