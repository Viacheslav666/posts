package ru.posts.grabber.token;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.posts.grabber.log.GrabberLogRedactor;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

/**
 * Reading ({@code wall.get}, {@code utils.resolveScreenName}) uses the app service key. The target
 * channel token is not a silent fallback: it is used for reads only when
 * {@code posts.grabber.vk.account-token-fallback} is explicitly true. Media upload and publishing
 * use only the channel token.
 */
public final class VaultGrabberTokenProvider implements GrabberTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(VaultGrabberTokenProvider.class);

    private final StaticGrabberTokenProvider serviceToken;
    private final ChannelRepository channels;
    private final SocialAccountRepository socialAccounts;
    private final WorkspaceDataKeyRepository keys;
    private final TokenCryptoService crypto;
    private final VkIdUserTokenRefresher vkTokenRefresher;
    private final boolean accountTokenFallback;

    public VaultGrabberTokenProvider(
            String serviceToken,
            ChannelRepository channels,
            SocialAccountRepository socialAccounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto) {
        this(serviceToken, channels, socialAccounts, keys, crypto, null, false);
    }

    public VaultGrabberTokenProvider(
            String serviceToken,
            ChannelRepository channels,
            SocialAccountRepository socialAccounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            VkIdUserTokenRefresher vkTokenRefresher) {
        this(serviceToken, channels, socialAccounts, keys, crypto, vkTokenRefresher, false);
    }

    public VaultGrabberTokenProvider(
            String serviceToken,
            ChannelRepository channels,
            SocialAccountRepository socialAccounts,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto,
            VkIdUserTokenRefresher vkTokenRefresher,
            boolean accountTokenFallback) {
        this.serviceToken = new StaticGrabberTokenProvider(serviceToken);
        this.channels = channels;
        this.socialAccounts = socialAccounts;
        this.keys = keys;
        this.crypto = crypto;
        this.vkTokenRefresher = vkTokenRefresher;
        this.accountTokenFallback = accountTokenFallback;
    }

    @Override
    public Optional<String> resolveVkToken(UUID workspaceId, UUID targetChannelId) {
        Optional<String> service = serviceToken.resolveVkToken(workspaceId, targetChannelId);
        if (service.isPresent()) {
            log.info("Grabber read token type=service workspaceId={} channelId={}", workspaceId, targetChannelId);
            return service;
        }
        if (!accountTokenFallback) {
            log.info("Grabber read token type=none workspaceId={} channelId={}", workspaceId, targetChannelId);
            return Optional.empty();
        }
        Optional<String> channel = channelToken(targetChannelId);
        if (channel.isPresent()) {
            log.info("Grabber read token type=channel workspaceId={} channelId={}", workspaceId, targetChannelId);
            return channel;
        }
        log.info("Grabber read token type=none workspaceId={} channelId={}", workspaceId, targetChannelId);
        return Optional.empty();
    }

    @Override
    public Optional<String> resolveTargetUploadToken(UUID workspaceId, UUID targetChannelId) {
        Optional<String> channel = channelToken(targetChannelId);
        if (channel.isEmpty()) {
            log.info("Grabber upload token type=none channelId={}", targetChannelId);
        } else {
            log.info("Grabber upload token type=channel channelId={}", targetChannelId);
        }
        return channel;
    }

    private Optional<String> channelToken(UUID channelId) {
        try {
            ChannelEntity channel =
                    channelId == null ? null : channels.findById(channelId).orElse(null);
            if (channel == null || channel.getSocialAccountId() == null || channel.getWorkspaceId() == null) {
                return Optional.empty();
            }
            if (vkTokenRefresher != null) {
                Optional<String> refreshed = vkTokenRefresher.refreshedAccessToken(channel.getSocialAccountId());
                if (refreshed.isPresent()) {
                    return refreshed;
                }
            }
            SocialAccountEntity account =
                    socialAccounts.findById(channel.getSocialAccountId()).orElse(null);
            if (account == null || account.getAccessTokenEnc() == null || account.getAccessTokenEnc().length == 0) {
                return Optional.empty();
            }
            WorkspaceDataKeyEntity key = keys.findById(channel.getWorkspaceId()).orElse(null);
            if (key == null || key.getDekEnc() == null) {
                return Optional.empty();
            }
            String token = crypto.unseal(crypto.unwrapDek(key.getDekEnc()), account.getAccessTokenEnc());
            return token == null || token.isBlank() ? Optional.empty() : Optional.of(token);
        } catch (RuntimeException ex) {
            log.warn(
                    "Grabber upload token unavailable for channel {}: {}",
                    channelId,
                    GrabberLogRedactor.redact(ex.getMessage()));
            return Optional.empty();
        }
    }
}
