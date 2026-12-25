package ru.posts.autopub.publish;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.autopub.content.AutopubDraft;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.OutboxEntity;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PostVariantEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.repository.OutboxRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;

/** Creates a scheduled post so the existing publisher pipeline delivers it to VK. */
@Service
@Profile("!openapi")
public class AutopubPublisher {

    private final PostRepository posts;
    private final PostVariantRepository variants;
    private final PublicationRepository publications;
    private final OutboxRepository outbox;

    public AutopubPublisher(
            PostRepository posts,
            PostVariantRepository variants,
            PublicationRepository publications,
            OutboxRepository outbox) {
        this.posts = posts;
        this.variants = variants;
        this.publications = publications;
        this.outbox = outbox;
    }

    @Transactional
    public UUID publish(ChannelEntity channel, UUID ruleId, AutopubDraft draft) {
        Instant now = Instant.now();
        PostEntity post = new PostEntity();
        post.setId(UuidV7.generate());
        post.setWorkspaceId(channel.getWorkspaceId());
        post.setProjectId(channel.getProjectId());
        post.setTitle(truncate(draft.text(), 80));
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("text", draft.text() == null ? "" : draft.text());
        content.put("mediaIds", List.of());
        if (draft.attachments() != null && !draft.attachments().isEmpty()) {
            content.put("stringAttachments", draft.attachments());
        }
        post.setBaseContent(content);
        post.setStatus("scheduled");
        post.setScheduledAt(now);
        post.setContentKind("post");
        post.setSourceType("autopub");
        post.setSourceRef(
                Map.of("ruleId", ruleId.toString(), "moduleDedup", draft.dedupKey() == null ? "" : draft.dedupKey()));
        post.setTimezone(channel.getTimezone() == null ? "Europe/Moscow" : channel.getTimezone());
        post.setCreatedAt(now);
        post.setUpdatedAt(now);
        posts.save(post);

        PostVariantEntity variant = new PostVariantEntity();
        variant.setId(UuidV7.generate());
        variant.setPostId(post.getId());
        variant.setChannelId(channel.getId());
        variant.setNetwork(channel.getNetwork());
        variant.setContent(content);
        Map<String, Object> options = new LinkedHashMap<>();
        if (draft.poll() != null) {
            options.put("poll", draft.poll());
        }
        variant.setOptions(options);
        variant.setCreatedAt(now);
        variant.setUpdatedAt(now);
        variants.save(variant);

        PublicationEntity publication = new PublicationEntity();
        publication.setId(UuidV7.generate());
        publication.setWorkspaceId(channel.getWorkspaceId());
        publication.setPostId(post.getId());
        publication.setVariantId(variant.getId());
        publication.setChannelId(channel.getId());
        publication.setNetwork(channel.getNetwork());
        publication.setRunAt(now);
        publication.setIdempotencyKey(
                "autopub:" + ruleId + ":" + (draft.dedupKey() == null ? post.getId() : draft.dedupKey()));
        publication.setState("pending");
        publication.setCreatedAt(now);
        publications.save(publication);

        OutboxEntity event = new OutboxEntity();
        event.setAggregate("post");
        event.setAggregateId(post.getId());
        event.setEventType("post.scheduled");
        event.setPayload(Map.of(
                "workspaceId",
                channel.getWorkspaceId().toString(),
                "postId",
                post.getId().toString(),
                "sourceType",
                "autopub",
                "status",
                "scheduled"));
        event.setCreatedAt(now);
        outbox.save(event);
        return post.getId();
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String compact = text.replace('\n', ' ').trim();
        return compact.length() <= max ? compact : compact.substring(0, max);
    }
}
