package ru.posts.scheduler.ord;

import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import ru.posts.ord.reporting.OrdChannelTokenResolver;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

/** Unseals social-account tokens so the scheduler can snapshot live ORD impressions. */
@Component
@Primary
public class SchedulerOrdChannelTokenResolver implements OrdChannelTokenResolver {

    private final ChannelRepository channelRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final WorkspaceDataKeyRepository keys;
    private final TokenCryptoService crypto;

    public SchedulerOrdChannelTokenResolver(
            ChannelRepository channelRepository,
            SocialAccountRepository socialAccountRepository,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto) {
        this.channelRepository = channelRepository;
        this.socialAccountRepository = socialAccountRepository;
        this.keys = keys;
        this.crypto = crypto;
    }

    @Override
    public Optional<String> resolveAccessToken(UUID workspaceId, UUID channelId) {
        ChannelEntity channel = channelRepository.findById(channelId).orElse(null);
        if (channel == null || channel.getSocialAccountId() == null) {
            return Optional.empty();
        }
        SocialAccountEntity account =
                socialAccountRepository.findById(channel.getSocialAccountId()).orElse(null);
        if (account == null || account.getAccessTokenEnc() == null) {
            return Optional.empty();
        }
        WorkspaceDataKeyEntity key = keys.findById(workspaceId).orElse(null);
        if (key == null || key.getDekEnc() == null) {
            return Optional.empty();
        }
        try {
            byte[] dek = crypto.unwrapDek(key.getDekEnc());
            String token = crypto.unseal(dek, account.getAccessTokenEnc());
            return token == null || token.isBlank() ? Optional.empty() : Optional.of(token);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
