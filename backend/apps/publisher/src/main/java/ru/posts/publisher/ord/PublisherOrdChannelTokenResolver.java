package ru.posts.publisher.ord;

import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import ru.posts.ord.reporting.OrdChannelTokenResolver;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.publisher.channel.ChannelAccessResolver;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.Network;

/** Supplies channel tokens for impression snapshots taken immediately before wall.delete. */
@Component
@Primary
public class PublisherOrdChannelTokenResolver implements OrdChannelTokenResolver {

    private final ChannelRepository channelRepository;
    private final ChannelAccessResolver channelAccessResolver;

    public PublisherOrdChannelTokenResolver(
            ChannelRepository channelRepository, ChannelAccessResolver channelAccessResolver) {
        this.channelRepository = channelRepository;
        this.channelAccessResolver = channelAccessResolver;
    }

    @Override
    public Optional<String> resolveAccessToken(UUID workspaceId, UUID channelId) {
        ChannelEntity channel = channelRepository.findById(channelId).orElse(null);
        if (channel == null || channel.getNetwork() == null) {
            return Optional.empty();
        }
        try {
            ChannelContext ctx = channelAccessResolver.context(
                    workspaceId, channelId, channel.getExternalId(), Network.fromCode(channel.getNetwork()));
            String token = ctx == null ? null : ctx.accessToken();
            return token == null || token.isBlank() ? Optional.empty() : Optional.of(token);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
