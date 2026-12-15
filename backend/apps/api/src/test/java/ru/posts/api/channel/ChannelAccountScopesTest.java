package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.SocialAccountEntity;

class ChannelAccountScopesTest {

    @Test
    void grantedScopesFromTokenResponseAreStored() {
        SocialAccountEntity account = new SocialAccountEntity();
        SocialConnectClient.OAuthToken token = new SocialConnectClient.OAuthToken(
                "vk2.a.token", "refresh", Instant.now(), "42", "Ivan", new String[] {"wall", "groups"});

        ChannelServiceImpl.applyGrantedScopes(account, token, "groups wall");

        assertThat(account.getScopes()).containsExactly("wall", "groups");
        assertThat(account.isScopesConfirmed()).isTrue();
        assertThat(account.getTokenVersion()).isEqualTo(1);
        assertThat(account.getRequestedScopes()).containsExactly("groups", "wall");
    }

    @Test
    void omittedScopeDoesNotClearStoredScopesAndMarksThemUnconfirmed() {
        SocialAccountEntity account = new SocialAccountEntity();
        account.setScopes(new String[] {"offline"});
        account.setScopesConfirmed(true);
        account.setTokenVersion(2);
        SocialConnectClient.OAuthToken token =
                new SocialConnectClient.OAuthToken("at", "rt", Instant.now(), "1", "Bot");

        ChannelServiceImpl.applyGrantedScopes(account, token, "groups wall");

        assertThat(account.getScopes()).containsExactly("offline");
        assertThat(account.isScopesConfirmed()).isFalse();
        assertThat(account.getTokenVersion()).isEqualTo(3);
        assertThat(account.getRequestedScopes()).containsExactly("groups", "wall");
    }

    @Test
    void explicitScopeChangeReplacesThePreviousGrant() {
        SocialAccountEntity account = new SocialAccountEntity();
        account.setScopes(new String[] {"wall", "groups", "vkid.personal_info"});
        account.setScopesConfirmed(true);
        SocialConnectClient.OAuthToken token = new SocialConnectClient.OAuthToken(
                "at", "rt", Instant.now(), "1", "Bot", new String[] {"wall", "groups"});

        ChannelServiceImpl.applyGrantedScopes(account, token);

        assertThat(account.getScopes()).containsExactly("wall", "groups");
        assertThat(account.isScopesConfirmed()).isTrue();
    }

    @Test
    void error15DoesNotRequireReauth() {
        assertThat(ChannelServiceImpl.probeRequiresReauth(15)).isFalse();
        assertThat(ChannelServiceImpl.probeRequiresReauth(1133)).isFalse();
        assertThat(ChannelServiceImpl.probeRequiresReauth(null)).isFalse();
        assertThat(ChannelServiceImpl.probeRequiresReauth(5)).isTrue();
    }
}
