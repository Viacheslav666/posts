package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.SocialAccountEntity;

class VkScopeLedgerTest {

    @Test
    void vk01_explicitGrantKeepsWallAndGroups() {
        SocialAccountEntity account = account("wall", "groups", "vkid.personal_info");

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.apply(account, new String[] {"wall", "groups", "vkid.personal_info"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("A");
        assertThat(account.getScopes()).containsExactly("wall", "groups", "vkid.personal_info");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.isPublishingPaused()).isFalse();
        assertThat(account.getLostScopes()).isEmpty();
    }

    @Test
    void vk02_omittedScopeKeepsLastKnownAndIsNotRevocation() {
        SocialAccountEntity account = account("wall", "groups", "vkid.personal_info");

        VkScopeLedger.Outcome outcome = VkScopeLedger.apply(account, null, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("B");
        assertThat(account.getScopes()).containsExactly("wall", "groups", "vkid.personal_info");
        assertThat(account.isScopesConfirmed()).isFalse();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.SCOPES_UNCONFIRMED);
        assertThat(account.isPublishingPaused()).isFalse();
    }

    @Test
    void vk03_explicitPersonalInfoLosesWallAndDoesNotInventScopes() {
        SocialAccountEntity account = account("wall", "groups", "photos", "vkid.personal_info");
        account.setRequestedScopes(new String[] {"wall", "groups", "photos"});

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.apply(account, new String[] {"vkid.personal_info"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("C");
        assertThat(account.getScopes()).containsExactly("vkid.personal_info");
        assertThat(account.getScopes()).doesNotContain("wall", "photos");
        assertThat(account.getLostScopes()).contains("wall", "groups", "photos");
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.MISSING_REQUIRED_SCOPES);
    }

    @Test
    void incompleteRefreshNeverClearsAnApiDenialEvenWithHistoricalWall() {
        for (String[] response : new String[][] {null, {"vkid.personal_info"}, {"groups"}}) {
            SocialAccountEntity account = account("wall", "groups");
            account.setPublishingPaused(true);
            account.setConnectionState(VkScopeLedger.MISSING_REQUIRED_SCOPES);
            VkScopeLedger.applyRefresh(account, response, Instant.now());
            assertThat(account.isPublishingPaused()).isTrue();
            assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.MISSING_REQUIRED_SCOPES);
            if (response == null) {
                assertThat(account.isScopesConfirmed()).isFalse();
            } else {
                assertThat(account.isScopesConfirmed()).isTrue();
                assertThat(account.getLostScopes()).isNotEmpty();
            }
        }
    }

    @Test
    void refreshPersonalInfoRecordsLostScopesTruthfullyWithoutMasking() {
        SocialAccountEntity account = account("wall", "groups", "photos", "vkid.personal_info");
        account.setRequestedScopes(new String[] {"wall", "groups", "photos"});

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.applyRefresh(account, new String[] {"vkid.personal_info"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("C");
        assertThat(account.getScopes()).containsExactly("vkid.personal_info");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.MISSING_REQUIRED_SCOPES);
        assertThat(account.getLostScopes()).containsExactly("wall", "groups", "photos");
    }

    @Test
    void refreshOmittingWallOrGroupsRecordsLostScopesTruthfully() {
        SocialAccountEntity account = account("wall", "groups", "photos");

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.applyRefresh(account, new String[] {"photos", "vkid.personal_info"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("C");
        assertThat(account.getScopes()).containsExactly("photos", "vkid.personal_info");
        assertThat(account.getLostScopes()).containsExactly("wall", "groups");
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.MISSING_REQUIRED_SCOPES);
    }

    @Test
    void refreshDroppingGroupsAloneIsRequiredPublishingLoss() {
        SocialAccountEntity account = account("wall", "groups", "photos");

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.applyRefresh(account, new String[] {"wall", "photos"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("C");
        assertThat(account.getLostScopes()).containsExactly("groups");
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.MISSING_REQUIRED_SCOPES);
    }

    @Test
    void applyNarrowedRetryingStoresActualScopesLostScopesAndTemporarilyPauses() {
        SocialAccountEntity account = account("wall", "groups", "photos", "video", "docs");
        Instant now = Instant.parse("2026-12-30T09:45:39Z");

        VkScopeLedger.Outcome outcome = VkScopeLedger.applyNarrowedRetrying(
                account,
                new String[] {"vkid.personal_info"},
                VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED_RETRYING,
                now);

        assertThat(outcome.scenario()).isEqualTo("NARROWED_RETRYING");
        assertThat(account.getScopes()).containsExactly("vkid.personal_info");
        assertThat(account.getLastKnownScopes()).containsExactly("wall", "groups", "photos", "video", "docs");
        assertThat(account.getLostScopes()).containsExactly("wall", "groups", "photos", "video", "docs");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.isPublishingPaused()).isTrue();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.TEMPORARILY_BLOCKED);
        assertThat(account.getConnectionReason())
                .isEqualTo(VkIdUserTokenRefresher.REASON_REFRESH_SCOPE_NARROWED_RETRYING);
        assertThat(account.getLastScopeChangeAt()).isEqualTo(now);
    }

    @Test
    void isNarrowedRefreshGrantDetectsPublishingAndMediaLosses() {
        String[] full = new String[] {"groups", "wall", "photos", "video", "docs", "vkid.personal_info"};

        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, null)).isFalse();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, full)).isFalse();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"vkid.personal_info"}))
                .isTrue();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"groups", "photos", "video", "docs"}))
                .isTrue();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"wall", "photos", "video", "docs"}))
                .isTrue();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"groups", "wall", "video", "docs"}))
                .isTrue();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"groups", "wall", "photos", "docs"}))
                .isTrue();
        assertThat(VkScopeLedger.isNarrowedRefreshGrant(full, new String[] {"groups", "wall", "photos", "video"}))
                .isTrue();
    }

    @Test
    void refreshKeepingWallAndGroupsStillAppliesPhotoLoss() {
        SocialAccountEntity account = account("wall", "groups", "photos");

        VkScopeLedger.Outcome outcome =
                VkScopeLedger.applyRefresh(account, new String[] {"wall", "groups"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("D");
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.PARTIAL_PERMISSIONS);
        assertThat(account.getLostScopes()).containsExactly("photos");
    }

    @Test
    void vk04_photosLossKeepsWallAndMarksPartial() {
        SocialAccountEntity account = account("wall", "groups", "photos");

        VkScopeLedger.Outcome outcome = VkScopeLedger.apply(account, new String[] {"wall", "groups"}, Instant.now());

        assertThat(outcome.scenario()).isEqualTo("D");
        assertThat(outcome.photosLost()).isTrue();
        assertThat(account.getScopes()).containsExactly("wall", "groups");
        assertThat(account.getLostScopes()).containsExactly("photos");
        assertThat(account.isPublishingPaused()).isFalse();
        assertThat(account.getConnectionState()).isEqualTo(VkScopeLedger.PARTIAL_PERMISSIONS);
    }

    @Test
    void vk05_requestedScopesAreNeverCopiedIntoTheGrant() {
        SocialAccountEntity account = account("vkid.personal_info");
        account.setRequestedScopes(new String[] {"wall", "groups", "photos"});

        VkScopeLedger.apply(account, new String[] {"vkid.personal_info"}, Instant.now());

        assertThat(account.getScopes()).containsExactly("vkid.personal_info");
        assertThat(account.getRequestedScopes()).containsExactly("wall", "groups", "photos");
    }

    private static SocialAccountEntity account(String... scopes) {
        SocialAccountEntity account = new SocialAccountEntity();
        account.setScopes(scopes);
        account.setLastKnownScopes(scopes);
        account.setScopesConfirmed(true);
        return account;
    }
}
