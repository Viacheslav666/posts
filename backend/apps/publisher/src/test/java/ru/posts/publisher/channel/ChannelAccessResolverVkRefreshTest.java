package ru.posts.publisher.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdUserTokenRefresher;
import ru.posts.social.api.AccessTokenKind;
import ru.posts.social.api.Network;

class ChannelAccessResolverVkRefreshTest {

    @Test
    void userTokenComesFromVkIdRefreshBeforeUnseal() {
        UUID accountId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        when(refresher.refreshedAccess(accountId))
                .thenReturn(Optional.of(
                        new VkIdUserTokenRefresher.RefreshedAccess("fresh-user-token", false, Set.of("ignored"), 99)));

        ChannelAccessResolver resolver = resolver(refresher, mock(TokenCryptoService.class), row(accountId));

        var ctx = resolver.context(UUID.randomUUID(), channelId, "-1", Network.VK, AccessTokenKind.USER);
        assertThat(ctx.accessToken()).isEqualTo("fresh-user-token");
        assertThat(ctx.grantedScopes()).containsExactly("old-scope");
        assertThat(ctx.tokenVersion()).isEqualTo(2);
        verify(refresher).refreshedAccess(accountId);
    }

    @Test
    void rotatedRefreshReplacesScopesAndTokenVersion() {
        UUID accountId = UUID.randomUUID();
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        when(refresher.refreshedAccess(accountId))
                .thenReturn(Optional.of(new VkIdUserTokenRefresher.RefreshedAccess(
                        "fresh-user-token", true, Set.of("wall", "groups"), 9)));

        ChannelAccessResolver resolver = resolver(refresher, mock(TokenCryptoService.class), row(accountId));

        var ctx = resolver.context(UUID.randomUUID(), UUID.randomUUID(), "-1", Network.VK, AccessTokenKind.USER);

        assertThat(ctx.accessToken()).isEqualTo("fresh-user-token");
        assertThat(ctx.grantedScopes()).containsExactlyInAnyOrder("wall", "groups");
        assertThat(ctx.tokenVersion()).isEqualTo(9);
    }

    @Test
    void withoutRefreshTheLoadedScopesStay() {
        UUID accountId = UUID.randomUUID();
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        when(refresher.refreshedAccess(accountId)).thenReturn(Optional.empty());
        TokenCryptoService crypto = mock(TokenCryptoService.class);
        when(crypto.unwrapDek(any())).thenThrow(new IllegalStateException("no"));

        ChannelAccessResolver resolver = resolver(refresher, crypto, row(accountId));

        var ctx = resolver.context(UUID.randomUUID(), UUID.randomUUID(), "-1", Network.VK, AccessTokenKind.USER);

        assertThat(ctx.accessToken()).isEqualTo("fallback");
        assertThat(ctx.grantedScopes()).containsExactly("old-scope");
        assertThat(ctx.tokenVersion()).isEqualTo(2);
    }

    @Test
    void botTokenStillWinsWithoutRefreshingTheUserAccount() {
        UUID accountId = UUID.randomUUID();
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        byte[] dekEnc = new byte[] {2};
        byte[] dek = new byte[] {9};
        byte[] bot = new byte[] {7};
        TokenCryptoService crypto = mock(TokenCryptoService.class);
        when(crypto.unwrapDek(dekEnc)).thenReturn(dek);
        when(crypto.unseal(dek, bot)).thenReturn("bot-token");
        ChannelAccessResolver.AccessRow stored = new ChannelAccessResolver.AccessRow(
                "t", "-1", bot, accountId, new byte[] {1}, dekEnc, "group", "active", Set.of("wall"), 4);

        ChannelAccessResolver resolver = resolver(refresher, crypto, stored);

        var ctx = resolver.context(UUID.randomUUID(), UUID.randomUUID(), "-1", Network.VK, AccessTokenKind.BOT);

        assertThat(ctx.accessToken()).isEqualTo("bot-token");
        assertThat(ctx.grantedScopes()).containsExactly("wall");
        assertThat(ctx.tokenVersion()).isEqualTo(4);
        verify(refresher, never()).refreshedAccess(any());
    }

    private static ChannelAccessResolver resolver(
            VkIdUserTokenRefresher refresher, TokenCryptoService crypto, ChannelAccessResolver.AccessRow stored) {
        return new ChannelAccessResolver(mock(JdbcClient.class), crypto, "fallback", refresher) {
            @Override
            protected AccessRow load(UUID id) {
                return stored;
            }
        };
    }

    private static ChannelAccessResolver.AccessRow row(UUID accountId) {
        return new ChannelAccessResolver.AccessRow(
                "t", "-1", null, accountId, new byte[] {1}, new byte[] {2}, "group", "active", Set.of("old-scope"), 2);
    }
}
