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
