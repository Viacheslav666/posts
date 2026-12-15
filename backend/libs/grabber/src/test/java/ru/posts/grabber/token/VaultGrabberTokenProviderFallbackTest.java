package ru.posts.grabber.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

class VaultGrabberTokenProviderFallbackTest {

    @Test
    void readUsesServiceKeyAndUploadIgnoresIt() {
        Fixture fixture = fixture("service-key", "user-token");

        assertThat(fixture.provider.resolveVkToken(fixture.workspaceId, fixture.channelId))
                .contains("service-key");
        assertThat(fixture.provider.resolveTargetUploadToken(fixture.workspaceId, fixture.channelId))
                .contains("user-token");
    }

    @Test
    void missingServiceKeyDoesNotReadWithTheChannelToken() {
        Fixture fixture = fixture("", "user-token");

        assertThat(fixture.provider.resolveVkToken(fixture.workspaceId, fixture.channelId))
                .isEmpty();
        assertThat(fixture.provider.resolveTargetUploadToken(fixture.workspaceId, fixture.channelId))
                .contains("user-token");
    }

    @Test
    void explicitAccountFallbackStillReadsWithTheChannelToken() {
        Fixture fixture = fixture("", "user-token", true);

        assertThat(fixture.provider.resolveVkToken(fixture.workspaceId, fixture.channelId))
                .contains("user-token");
    }

    @Test
    void missingServiceKeyAndChannelTokenAreEmpty() {
        Fixture fixture = fixture("  ", null);

        assertThat(fixture.provider.resolveVkToken(fixture.workspaceId, fixture.channelId))
                .isEmpty();
        assertThat(fixture.provider.resolveTargetUploadToken(fixture.workspaceId, fixture.channelId))
                .isEmpty();
    }

    private static Fixture fixture(String serviceKey, String userToken) {
        return fixture(serviceKey, userToken, false);
    }

    private static Fixture fixture(String serviceKey, String userToken, boolean accountTokenFallback) {
        UUID channelId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        ChannelEntity channel = new ChannelEntity();
        channel.setId(channelId);
        channel.setWorkspaceId(workspaceId);
        channel.setSocialAccountId(accountId);
        ChannelRepository channels = mock(ChannelRepository.class);
        when(channels.findById(channelId)).thenReturn(Optional.of(channel));
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        when(refresher.refreshedAccessToken(accountId)).thenReturn(Optional.ofNullable(userToken));
        SocialAccountRepository accounts = mock(SocialAccountRepository.class);
        when(accounts.findById(accountId)).thenReturn(Optional.empty());
        VaultGrabberTokenProvider provider = new VaultGrabberTokenProvider(
                serviceKey,
                channels,
                accounts,
                mock(WorkspaceDataKeyRepository.class),
                mock(TokenCryptoService.class),
                refresher,
                accountTokenFallback);
        return new Fixture(provider, workspaceId, channelId);
    }

    private record Fixture(VaultGrabberTokenProvider provider, UUID workspaceId, UUID channelId) {}
}
