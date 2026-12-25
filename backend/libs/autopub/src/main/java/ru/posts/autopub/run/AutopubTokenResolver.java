package ru.posts.autopub.run;

import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WorkspaceDataKeyEntity;
import ru.posts.persistence.repository.WorkspaceDataKeyRepository;
import ru.posts.security.crypto.TokenCryptoService;

public class AutopubTokenResolver {

    private final TokenCryptoService crypto;
    private final WorkspaceDataKeyRepository keys;

    public AutopubTokenResolver(TokenCryptoService crypto, WorkspaceDataKeyRepository keys) {
        this.crypto = crypto;
        this.keys = keys;
    }

    public String groupToken(ChannelEntity channel) {
        if (channel == null || channel.getWorkspaceId() == null) {
            return null;
        }
        byte[] blob = channel.getGroupTokenEnc();
        if (blob == null || blob.length <= 1) {
            return null;
        }
        WorkspaceDataKeyEntity key = keys.findById(channel.getWorkspaceId()).orElse(null);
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
