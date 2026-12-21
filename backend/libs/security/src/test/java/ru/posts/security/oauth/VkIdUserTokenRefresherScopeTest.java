package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.SocialAccountEntity;

class VkIdUserTokenRefresherScopeTest {

    @Test
    void confirmedScopesWithWallAreSentAsStored() {
        SocialAccountEntity account =
                account(true, new String[] {"wall", "groups", "vkid.personal_info"}, new String[0]);

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "groups wall"))
                .isEqualTo("wall groups vkid.personal_info");
    }

    @Test
    void onlyPersonalInfoFallsBackToConfiguredChannelScopes() {
        SocialAccountEntity account = account(true, new String[] {"vkid.personal_info"}, new String[0]);

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "groups wall"))
                .isEqualTo("groups wall");
    }

    @Test
    void unconfirmedScopesAreTheUnionOfRequestedAndCurrent() {
        SocialAccountEntity account =
                account(false, new String[] {"vkid.personal_info"}, new String[] {"groups", "wall"});

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "groups wall"))
                .isEqualTo("groups wall vkid.personal_info");
    }

    @Test
    void requestedPersonalInfoAloneDoesNotReplaceBroaderChannelScopes() {
        SocialAccountEntity account =
                account(false, new String[] {"vkid.personal_info"}, new String[] {"vkid.personal_info"});

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "groups wall"))
                .isEqualTo("groups wall");
    }

    @Test
    void confirmedWallDoesNotPickUpExtraRequestedScopes() {
        SocialAccountEntity account = account(true, new String[] {"Wall"}, new String[] {"groups", "photos"});

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "groups wall"))
                .isEqualTo("Wall");
    }

    @Test
    void emptyScopeListOmitsTheParameter() {
        SocialAccountEntity account = account(false, new String[0], new String[0]);

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "   ")).isNull();
    }

    @Test
    void duplicatesAreDroppedAndOrderStaysStable() {
        SocialAccountEntity account =
                account(false, new String[] {"vkid.personal_info", "wall"}, new String[] {"wall", "groups", "wall"});

        assertThat(VkIdUserTokenRefresher.scopeForRefresh(account, "photos"))
                .isEqualTo("wall groups vkid.personal_info");
    }

    private static SocialAccountEntity account(boolean confirmed, String[] scopes, String[] requested) {
        SocialAccountEntity account = new SocialAccountEntity();
        account.setScopesConfirmed(confirmed);
        account.setScopes(scopes);
        account.setRequestedScopes(requested);
        return account;
    }
}
