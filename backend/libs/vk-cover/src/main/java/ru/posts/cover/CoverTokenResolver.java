package ru.posts.cover;

import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

/** Unseals the channel user token. Missing secrets stay null. */
public class CoverTokenResolver {

    private final SocialAccountRepository socialAccountRepository;
    private final WorkspaceDataKeyRepository keys;
    private final TokenCryptoService crypto;

    public CoverTokenResolver(
            SocialAccountRepository socialAccountRepository,
            WorkspaceDataKeyRepository keys,
            TokenCryptoService crypto) {
        this.socialAccountRepository = socialAccountRepository;
        this.keys = keys;
        this.crypto = crypto;
    }

    public String resolveUserToken(ChannelEntity channel) {
        if (channel == null || channel.getWorkspaceId() == null) {
            return null;
        }
        if (channel.getSocialAccountId() != null) {
            SocialAccountEntity account = socialAccountRepository
                    .findById(channel.getSocialAccountId())
                    .orElse(null);
            if (account != null && account.getAccessTokenEnc() != null && account.getAccessTokenEnc().length > 0) {
                String token = unseal(channel.getWorkspaceId(), account.getAccessTokenEnc());
                if (token != null) {
                    return token;
                }
            }
        }
        if (channel.getGroupTokenEnc() != null && channel.getGroupTokenEnc().length > 0) {
            return unseal(channel.getWorkspaceId(), channel.getGroupTokenEnc());
        }
        return null;
    }

    private String unseal(java.util.UUID workspaceId, byte[] blob) {
        WorkspaceDataKeyEntity key = keys.findById(workspaceId).orElse(null);
        if (key == null || key.getDekEnc() == null) {
            return null;
        }
        try {
            return crypto.unseal(crypto.unwrapDek(key.getDekEnc()), blob);
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
