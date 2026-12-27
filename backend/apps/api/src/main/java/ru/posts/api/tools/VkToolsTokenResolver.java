package ru.posts.api.tools;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.posts.api.channel.VkSocialAccountTokenRefreshService;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.SocialAccountRepository;

/** Resolves the connected VK user token. Grabber service keys are never used. */
@Component
@Profile("!openapi")
public class VkToolsTokenResolver {

    public record Token(String accessToken, String rateKey, UUID socialAccountId) {}

    private final ChannelRepository channelRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final WorkspaceTokenVault tokenVault;
    private final VkSocialAccountTokenRefreshService tokenRefresh;

    public VkToolsTokenResolver(
            ChannelRepository channelRepository,
            SocialAccountRepository socialAccountRepository,
            WorkspaceTokenVault tokenVault,
            VkSocialAccountTokenRefreshService tokenRefresh) {
        this.channelRepository = channelRepository;
        this.socialAccountRepository = socialAccountRepository;
        this.tokenVault = tokenVault;
        this.tokenRefresh = tokenRefresh;
    }

    public ChannelEntity requireVkChannel(UUID channelId) {
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        if (!"vk".equals(channel.getNetwork())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Инструмент доступен только для каналов VK");
        }
        return channel;
    }

    public Token requireChannelToken(ChannelEntity channel) {
        if (channel.getSocialAccountId() == null) {
            throw missingToken();
        }
        SocialAccountEntity account =
                socialAccountRepository.findById(channel.getSocialAccountId()).orElseThrow(this::missingToken);
        return unseal(channel.getWorkspaceId(), account);
    }

    public Token requireWorkspaceToken(UUID workspaceId) {
        return socialAccountRepository.findByWorkspaceId(workspaceId).stream()
                .filter(account -> "vk".equals(account.getNetwork()))
                .findFirst()
                .map(account -> unseal(workspaceId, account))
                .orElseThrow(this::missingToken);
    }

    /** Community token for wall moderation when the user token cannot delete the post. */
    public Token communityToken(ChannelEntity channel) {
        if (channel == null || channel.getGroupTokenEnc() == null || channel.getGroupTokenEnc().length == 0) {
            return null;
        }
        String token = tokenVault.unseal(channel.getWorkspaceId(), channel.getGroupTokenEnc());
        if (token == null || token.isBlank()) {
            return null;
        }
        UUID rateId = channel.getId() == null ? channel.getWorkspaceId() : channel.getId();
        return new Token(token, "vk-group-" + rateId, channel.getSocialAccountId());
    }

    private Token unseal(UUID workspaceId, SocialAccountEntity account) {
        SocialAccountEntity fresh = tokenRefresh.ensureFresh(account);
        String token = tokenVault.unseal(workspaceId, fresh.getAccessTokenEnc());
        if (token == null || token.isBlank()) {
            throw missingToken();
        }
        return new Token(token, fresh.getId().toString(), fresh.getId());
    }

    private ApiException missingToken() {
        return new ApiException(
                HttpStatus.CONFLICT,
                ProblemCodes.CHANNEL_REAUTH_REQUIRED,
                "Подключите аккаунт VK в разделе Группы, чтобы пользоваться инструментами");
    }
}
