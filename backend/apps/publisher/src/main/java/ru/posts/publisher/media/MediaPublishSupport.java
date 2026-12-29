package ru.posts.publisher.media;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import ru.posts.persistence.jdbc.AccountMediaCacheJdbc;
import ru.posts.persistence.jdbc.ChannelMediaCacheJdbc;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.PublicationClaim;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.MediaAssetRef;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.RemoteMediaRef;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;
import ru.posts.social.vk.VkErrorPolicy;
import ru.posts.social.vk.VkSocialAdapter;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Resolves {@code mediaIds} from the claim, downloads bytes from S3 when configured, reuses
 * {@code channel_media_cache}, and uploads missing assets via {@link SocialAdapter#uploadMedia}.
 *
 * <p>Stories ({@code contentKind=story}) load original bytes into {@link PostVariantMeta#MEDIA} for
 * {@code publishStory} (BE-24). Networks with {@code features.inlineMediaPublish=true} (Telegram)
 * keep pending wall-post bytes in {@code meta.media} so the adapter can send them as part of {@code
 * publish}; file_ids returned in {@link PublishResult#uploadedMediaByAssetId()} are cached
 * afterwards (BE-28).
 */
@Service
public class MediaPublishSupport {

    private static final Logger log = LoggerFactory.getLogger(MediaPublishSupport.class);
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final MediaAssetLoadJdbc mediaAssetLoadJdbc;
    private final ChannelMediaCacheJdbc channelMediaCacheJdbc;
    private final AccountMediaCacheJdbc accountMediaCacheJdbc;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<S3Client> s3Client;
    private final PublisherS3Properties s3Properties;

    public MediaPublishSupport(
            MediaAssetLoadJdbc mediaAssetLoadJdbc,
            ChannelMediaCacheJdbc channelMediaCacheJdbc,
            AccountMediaCacheJdbc accountMediaCacheJdbc,
            ObjectMapper objectMapper,
            ObjectProvider<S3Client> s3Client,
            PublisherS3Properties s3Properties) {
        this.mediaAssetLoadJdbc = mediaAssetLoadJdbc;
        this.channelMediaCacheJdbc = channelMediaCacheJdbc;
        this.accountMediaCacheJdbc = accountMediaCacheJdbc;
        this.objectMapper = objectMapper;
        this.s3Client = s3Client;
        this.s3Properties = s3Properties;
        if (!s3Properties.isEnabled() || s3Client.getIfAvailable() == null) {
            log.warn("media_storage_unconfigured: local media cannot be published");
        }
    }

    public record EnrichResult(PostVariantContent content, boolean usedAccountCachedMedia) {}

    /** Options + fingerprint only (safe for findExisting / UNKNOWN_OUTCOME). */
    public PostVariantContent withOptionsMeta(PublicationClaim claim, PostVariantContent base) {
        Map<String, Object> meta = new LinkedHashMap<>(base.meta());
        Map<String, Object> options = parseOptions(claim.optionsJson());
        if (!options.isEmpty()) {
            meta.put(PostVariantMeta.OPTIONS, options);
        }
        String fingerprint = sha16(claim.idempotencyKey());
        if (fingerprint != null) {
            meta.put(PostVariantMeta.IDEMPOTENCY_FINGERPRINT, fingerprint);
        }
        return base.withMeta(meta);
    }

    public PostVariantContent enrich(
            PublicationClaim claim, PostVariantContent base, SocialAdapter adapter, ChannelContext ctx) {
        return enrichDetailed(claim, base, adapter, ctx, true).content();
    }

    public EnrichResult enrichDetailed(
            PublicationClaim claim,
            PostVariantContent base,
            SocialAdapter adapter,
            ChannelContext ctx,
            boolean allowAccountCache) {
        return enrichDetailed(claim, base, adapter, ctx, allowAccountCache, Set.of());
    }

    public EnrichResult enrichDetailed(
            PublicationClaim claim,
            PostVariantContent base,
            SocialAdapter adapter,
            ChannelContext ctx,
            boolean allowAccountCache,
            Set<String> lostVkScopes) {
        PostVariantContent withMeta = withOptionsMeta(claim, base);
        if ("story".equals(claim.contentKind())) {
            return new EnrichResult(enrichStory(claim, withMeta), false);
        }
        Map<String, Object> meta = new LinkedHashMap<>(withMeta.meta());

        List<UUID> mediaIds = parseMediaIds(claim.mediaIdsJson());
        List<MediaAssetRef> assets = loadAssets(claim.workspaceId(), mediaIds);
        List<String> attachments = new ArrayList<>();
        List<MediaAssetRef> pendingUpload = new ArrayList<>();
        List<Integer> uploadPositions = new ArrayList<>();
        boolean usedAccountCachedMedia = false;
        UUID socialAccountId = ctx == null ? null : ctx.socialAccountId();

        for (MediaAssetRef asset : assets) {
            UUID assetId = UUID.fromString(asset.id());
            Optional<ChannelMediaCacheJdbc.CachedMedia> channelCached =
                    channelMediaCacheJdbc.find(claim.channelId(), assetId);
            if (channelCached.isPresent()) {
                attachments.add(channelCached.get().remoteRef());
                continue;
            }
            if (allowAccountCache && socialAccountId != null && accountMediaCacheJdbc != null) {
                Optional<AccountMediaCacheJdbc.CachedMedia> accountCached =
                        accountMediaCacheJdbc.find(socialAccountId, assetId);
                if (accountCached.isPresent()) {
                    attachments.add(accountCached.get().remoteRef());
                    usedAccountCachedMedia = true;
                    continue;
                }
            }
            uploadPositions.add(attachments.size());
            attachments.add(null);
            pendingUpload.add(asset);
        }

        // Validate the entire batch before uploading anything. Cached VK references need no upload.
        if ("vk".equals(claim.network())) {
            for (MediaAssetRef asset : pendingUpload) {
                String scope = VkSocialAdapter.uploadScope(asset);
                if (VkErrorPolicy.hasScope(lostVkScopes, scope)) {
                    throw new SocialApiException(
                            ErrorClass.PERMISSION,
                            "VK upload permission unavailable: " + scope,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            "missing_scope:" + scope,
                            ctx.tokenVersion());
                }
            }
        }

        boolean inlineMediaPublish =
                Boolean.TRUE.equals(adapter.capabilities().features().get("inlineMediaPublish"));

        if (inlineMediaPublish) {
            attachments.removeIf(java.util.Objects::isNull);
            List<MediaAssetRef> pendingWithBytes = loadInline(pendingUpload);
            if (!pendingWithBytes.isEmpty()) {
                meta.put(PostVariantMeta.MEDIA, pendingWithBytes);
            }
        } else {
            Instant expires = Instant.now().plus(7, ChronoUnit.DAYS);
            int next = 0;
            for (MediaAssetRef asset : pendingUpload) {
                MediaAssetRef withBytes = ensureBytes(asset);
                RemoteMediaRef remote = adapter.uploadMedia(ctx, withBytes);
                if (remote == null
                        || remote.attachmentId() == null
                        || remote.attachmentId().isBlank()) {
                    throw failure("media_upload_rejected");
                }
                attachments.set(uploadPositions.get(next++), remote.attachmentId());
                String kind = remote.kind() == null ? "other" : normalizeCacheKind(remote.kind());
                UUID assetId = UUID.fromString(asset.id());
                channelMediaCacheJdbc.upsert(claim.channelId(), assetId, remote.attachmentId(), kind, expires);
                if (allowAccountCache && socialAccountId != null && accountMediaCacheJdbc != null) {
                    accountMediaCacheJdbc.upsert(socialAccountId, assetId, remote.attachmentId(), kind, expires);
                }
            }
        }

        // BE-29: passthrough VK string attachments (photo-1_2, …) already validated by API.
        attachments.addAll(parseStringList(claim.stringAttachmentsJson()));

        if (!attachments.isEmpty()) {
            meta.put(PostVariantMeta.ATTACHMENTS, attachments);
        }
        return new EnrichResult(withMeta.withMeta(meta), usedAccountCachedMedia);
    }

    /** Drops account-level cache rows so the next enrich uploads into the target group. */
    public void dropAccountCache(PublicationClaim claim, ChannelContext ctx) {
        if (claim == null || ctx == null || ctx.socialAccountId() == null || accountMediaCacheJdbc == null) {
            return;
        }
        for (UUID mediaId : parseMediaIds(claim.mediaIdsJson())) {
            accountMediaCacheJdbc.delete(ctx.socialAccountId(), mediaId);
        }
    }

    /**
     * Stories upload via {@code publishStory} (VK stories.* / OK moments.*), not wall {@code
     * uploadMedia}. Load original bytes from S3 into {@link PostVariantMeta#MEDIA}.
     */
    private PostVariantContent enrichStory(PublicationClaim claim, PostVariantContent withMeta) {
        Map<String, Object> meta = new LinkedHashMap<>(withMeta.meta());
        List<UUID> mediaIds = parseMediaIds(claim.mediaIdsJson());
        List<MediaAssetRef> assets = loadAssets(claim.workspaceId(), mediaIds);
        List<MediaAssetRef> withBytes = loadInline(assets);
        if (!withBytes.isEmpty()) {
            meta.put(PostVariantMeta.MEDIA, List.copyOf(withBytes));
        }
        // Default VK add_to_news=true unless variant options override.
        Map<String, Object> options = new LinkedHashMap<>(PostVariantMeta.options(meta));
        if (!options.containsKey("addToNews")) {
            options.put("addToNews", true);
        }
        meta.put(PostVariantMeta.OPTIONS, options);
        return withMeta.withMeta(meta);
    }

    /** Persist file_ids / remote refs returned by inline-media publish (Telegram albums). */
    public void cacheUploadedFromPublish(UUID channelId, PublishResult result) {
        if (result == null
                || result.uploadedMediaByAssetId() == null
                || result.uploadedMediaByAssetId().isEmpty()) {
            return;
        }
        Instant expires = Instant.now().plus(7, ChronoUnit.DAYS);
        for (Map.Entry<String, RemoteMediaRef> entry :
                result.uploadedMediaByAssetId().entrySet()) {
            if (entry.getKey() == null
                    || entry.getValue() == null
                    || entry.getValue().attachmentId() == null) {
                continue;
            }
            try {
                UUID assetId = UUID.fromString(entry.getKey());
                RemoteMediaRef remote = entry.getValue();
                channelMediaCacheJdbc.upsert(
                        channelId,
                        assetId,
                        remote.attachmentId(),
                        remote.kind() == null ? "other" : normalizeCacheKind(remote.kind()),
                        expires);
            } catch (IllegalArgumentException ex) {
                log.warn("Skipping cache for non-UUID media key {}: {}", entry.getKey(), ex.getMessage());
            }
        }
    }

    private List<MediaAssetRef> loadAssets(UUID workspaceId, List<UUID> mediaIds) {
        if (mediaIds.isEmpty()) {
            return List.of();
        }
        List<MediaAssetLoadJdbc.MediaAssetRow> rows = mediaAssetLoadJdbc.findReady(workspaceId, mediaIds);
        List<MediaAssetRef> out = new ArrayList<>();
        if (rows.size() != mediaIds.size()) throw failure("media_object_missing");
        for (MediaAssetLoadJdbc.MediaAssetRow row : rows) {
            if ("processing".equals(row.status()) || "uploading".equals(row.status()))
                throw failure("media_read_retryable");
            if (!"ready".equals(row.status())) throw failure("media_integrity_failed");
            out.add(new MediaAssetRef(
                    row.id().toString(), row.kind(), row.mime(), row.sizeBytes(), row.sha256(), row.s3Key(), null));
        }
        return out;
    }

    static SocialApiException failure(String code) {
        return new SocialApiException(
                "media_read_retryable".equals(code) ? ErrorClass.RETRYABLE : ErrorClass.PERMANENT,
                code,
                null,
                null,
                null,
                null,
                null,
                null,
                code);
    }

    private List<MediaAssetRef> loadInline(List<MediaAssetRef> assets) {
        long remaining = Runtime.getRuntime().maxMemory() / 4;
        List<MediaAssetRef> loaded = new ArrayList<>();
        for (MediaAssetRef asset : assets) {
            MediaAssetRef file = ensureBytes(asset, remaining);
            remaining -= file.sizeBytes();
            loaded.add(file);
        }
        return loaded;
    }

    MediaAssetRef ensureBytes(MediaAssetRef asset) {
        return ensureBytes(asset, Runtime.getRuntime().maxMemory() / 4);
    }

    private MediaAssetRef ensureBytes(MediaAssetRef asset, long remaining) {
        if (asset.s3Key() == null || asset.s3Key().isBlank()) throw failure("media_object_missing");
        S3Client client = s3Client.getIfAvailable();
        if (client == null
                || !s3Properties.isEnabled()
                || s3Properties.getBucket() == null
                || s3Properties.getBucket().isBlank()) throw failure("media_storage_unconfigured");
        try (var stream = client.getObject(GetObjectRequest.builder()
                .bucket(s3Properties.getBucket())
                .key(asset.s3Key())
                .build())) {
            Long length = stream.response().contentLength();
            if (length != null && (length > remaining || length > StoredMedia.maxBytes(asset))) {
                stream.abort();
                throw failure("media_size_limit");
            }
            if (length == null || length <= 0 || (asset.sizeBytes() > 0 && length != asset.sizeBytes())) {
                stream.abort();
                throw failure("media_integrity_failed");
            }
            byte[] data = new byte[length.intValue()];
            if (stream.readNBytes(data, 0, data.length) != data.length || stream.read() != -1) {
                stream.abort();
                throw failure("media_integrity_failed");
            }
            return StoredMedia.validate(asset, data);
        } catch (S3Exception e) {
            throw failure(
                    switch (e.statusCode()) {
                        case 401, 403 -> "media_storage_forbidden";
                        case 404 -> "media_object_missing";
                        default -> "media_read_retryable";
                    });
        } catch (SdkClientException | IOException e) {
            throw failure("media_read_retryable");
        }
    }

    private Map<String, Object> parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank() || "{}".equals(optionsJson.trim())) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(optionsJson, MAP);
        } catch (Exception ex) {
            log.warn("Failed to parse options JSON: {}", ex.getMessage());
            return Map.of();
        }
    }

    private List<UUID> parseMediaIds(String mediaIdsJson) {
        if (mediaIdsJson == null || mediaIdsJson.isBlank() || "[]".equals(mediaIdsJson.trim())) {
            return List.of();
        }
        try {
            List<String> raw = objectMapper.readValue(mediaIdsJson, STRING_LIST);
            List<UUID> out = new ArrayList<>();
            for (String id : raw) {
                out.add(UUID.fromString(id));
            }
            return out;
        } catch (Exception ex) {
            throw failure("media_integrity_failed");
        }
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return List.of();
        }
        try {
            List<String> raw = objectMapper.readValue(json, STRING_LIST);
            List<String> out = new ArrayList<>();
            for (String value : raw) {
                if (value != null && !value.isBlank()) {
                    out.add(value.trim());
                }
            }
            return List.copyOf(out);
        } catch (Exception ex) {
            throw failure("media_integrity_failed");
        }
    }

    private static String normalizeCacheKind(String kind) {
        String k = kind == null ? "other" : kind.toLowerCase(Locale.ROOT);
        if (k.contains("photo") || k.contains("image")) {
            return "photo";
        }
        if (k.contains("clip")) {
            return "clip";
        }
        if (k.contains("video") || k.contains("movie")) {
            return "video";
        }
        if (k.contains("doc") || k.contains("file")) {
            return "doc";
        }
        if (k.contains("audio")) {
            return "audio";
        }
        return "other";
    }

    private static String sha16(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of()
                    .formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 16);
        } catch (Exception ex) {
            return value;
        }
    }
}
