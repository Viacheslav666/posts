package ru.posts.social.vk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.MediaAssetRef;
import ru.posts.social.api.Network;
import ru.posts.social.api.NetworkCapabilities;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.PublishReconciliation;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.ReconciliationMode;
import ru.posts.social.api.RemoteMediaRef;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;
import ru.posts.social.api.TokenRefreshRequest;
import ru.posts.social.api.TokenSet;
import ru.posts.social.vk.emulator.VkEmulatorReconciliation;
import ru.posts.social.vk.oauth.VkOAuthState;

/**
 * Production VK API adapter (API 5.199): {@code wall.post} with media/options, uploads, pin,
 * comment, and UNKNOWN_OUTCOME reconciliation (BE-23 / ADR-0012).
 */
public class VkSocialAdapter implements SocialAdapter {

    private static final Logger log = LoggerFactory.getLogger(VkSocialAdapter.class);
    private static final long PHOTO_MAX_BYTES = 50L * 1024 * 1024;
    private static final int MAX_ATTACHMENTS = 10;

    private final RestClient restClient;
    private final RestClient absoluteClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String tokenUrl;
    private final String clientId;
    private final String apiVersion;
    private final ReconciliationMode reconciliationMode;
    private final int findExistingScanLimit;
    private final long findExistingTimeWindowSeconds;
    private final ApiCallThrottle throttle;

    public VkSocialAdapter(VkAdapterProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, ApiCallThrottle.NONE);
    }

    public VkSocialAdapter(VkAdapterProperties properties, ObjectMapper objectMapper, ApiCallThrottle throttle) {
        this.baseUrl = trimTrailingSlash(properties.baseUrl(), "https://api.vk.com");
        this.tokenUrl = trimTrailingSlash(properties.tokenUrl(), "https://id.vk.ru/oauth2/auth");
        this.clientId = properties.clientId() == null ? "" : properties.clientId();
        this.apiVersion =
                properties.apiVersion() == null || properties.apiVersion().isBlank()
                        ? "5.199"
                        : properties.apiVersion();
        this.objectMapper = objectMapper;
        this.reconciliationMode = properties.reconciliation();
        this.findExistingScanLimit = Math.max(1, properties.findExistingScanLimit());
        this.findExistingTimeWindowSeconds = Math.max(1, properties.findExistingTimeWindowSeconds());
        this.throttle = throttle == null ? ApiCallThrottle.NONE : throttle;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
        this.absoluteClient =
                RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public Network network() {
        return Network.VK;
    }

    @Override
    public NetworkCapabilities capabilities() {
        Map<String, Boolean> features = new LinkedHashMap<>();
        features.put("wallPost", true);
        features.put("guidIdempotency", true);
        features.put("wallPhotoUpload", true);
        features.put("wallVideoUpload", true);
        features.put("wallDocUpload", true);
        features.put("stories", true);
        features.put("pin", true);
        features.put("firstComment", true);
        features.put("closeComments", true);
        features.put("muteNotifications", true);
        features.put("signed", true);
        features.put("copyright", true);
        features.put("geo", true);
        features.put("donut", true);
        features.put("poll", true);
        features.put("carousel", true);
        features.put("grid", true);
        // VK wall.post has no co-owners param. Action button is sent as action_button JSON.
        features.put("coOwners", false);
        features.put("actionButton", true);
        features.put("clips", true);
        features.putAll(VkSocialModerationAdapter.allModerationFeatures(true));
        return new NetworkCapabilities(Network.VK, true, true, true, Map.copyOf(features));
    }

    @Override
    public PublishResult publish(ChannelContext ctx, PostVariantContent content, String idempotencyKey) {
        rejectUnpostable(ctx, "wall.post");
        Map<String, Object> options = PostVariantMeta.options(content == null ? Map.of() : content.meta());
        if (options.get("repost") instanceof Map<?, ?> repost && !repost.isEmpty()) {
            return publishRepost(ctx, content, repost);
        }
        rejectUnsupportedOptions(options);

        List<String> attachments =
                new ArrayList<>(PostVariantMeta.attachments(content == null ? Map.of() : content.meta()));
        attachments.addAll(uploadPendingMedia(ctx, content));
        if (options.get("poll") instanceof Map<?, ?> poll) {
            String pollAttachment = createPoll(ctx, poll);
            if (pollAttachment != null) {
                attachments.add(pollAttachment);
            }
        }
        if (attachments.size() > MAX_ATTACHMENTS) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT, "VK allows at most " + MAX_ATTACHMENTS + " attachments per post");
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        if (VkWallPostGate.postFromGroup(ctx.externalId(), ctx.channelType())) {
            form.add("from_group", "1");
        }
        form.add("message", content == null || content.text() == null ? "" : content.text());
        form.add("guid", idempotencyKey);
        if (!attachments.isEmpty()) {
            form.add("attachments", String.join(",", attachments));
        }
        applyActionButton(form, options);
        applyWallPostOptions(form, options);
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.post");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.post")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            PublishResult result = parseWallPost(body, ctx.externalId(), "wall.post", ctx);
            if (truthy(options.get("closeComments"))) {
                try {
                    closeComments(ctx, result.remotePostId());
                } catch (RuntimeException ex) {
                    log.warn(
                            "VK wall.closeComments failed for {}: {}",
                            result.remotePostId(),
                            VkFailureLog.redact(ex.toString()));
                }
            }
            return result;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex, "wall.post", ctx);
        } catch (ResourceAccessException ex) {
            throw new SocialApiException(
                    ErrorClass.UNKNOWN_OUTCOME, "VK call interrupted: " + ex.getMessage(), null, null, ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK transport error: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public PublishResult publishStory(ChannelContext ctx, PostVariantContent content, String idempotencyKey) {
        rejectUnpostable(ctx, "stories.save");
        boolean video = content != null && content.isVideo();
        String uploadMethod = video ? "stories.getVideoUploadServer" : "stories.getPhotoUploadServer";
        String saveMethod = "stories.save";
        try {
            MultiValueMap<String, String> serverForm = new LinkedMultiValueMap<>();
            serverForm.add("group_id", stripMinus(ctx.externalId()));
            serverForm.add("add_to_news", addToNews(content) ? "1" : "0");
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                serverForm.add("guid", idempotencyKey);
            }
            if (content != null
                    && content.linkUrl() != null
                    && !content.linkUrl().isBlank()) {
                serverForm.add("link_url", content.linkUrl());
                if (content.linkText() != null && !content.linkText().isBlank()) {
                    serverForm.add("link_text", content.linkText());
                }
            }
            serverForm.add("access_token", token(ctx));
            serverForm.add("v", apiVersion);
            acquire(ctx, uploadMethod);
            JsonNode serverBody = restClient
                    .post()
                    .uri("/method/" + uploadMethod)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(serverForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(serverBody, uploadMethod, ctx);
            String uploadUrl = serverBody.path("response").path("upload_url").asText(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new SocialApiException(ErrorClass.RETRYABLE, "VK stories missing upload_url");
            }

            byte[] bytes = storyBytes(content, video);
            MultipartBodyBuilder multipart = new MultipartBodyBuilder();
            String filename = video ? "story.mp4" : "story.jpg";
            String mime = video ? "video/mp4" : "image/jpeg";
            String partName = video ? "video_file" : "file";
            multipart
                    .part(partName, new ByteArrayResource(bytes) {
                        @Override
                        public String getFilename() {
                            return filename;
                        }
                    })
                    .contentType(MediaType.parseMediaType(mime));

            JsonNode uploadBody = absoluteClient
                    .post()
                    .uri(URI.create(uploadUrl))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart.build())
                    .retrieve()
                    .body(JsonNode.class);
            VkUploadResponses.requireStoryUpload(uploadBody);

            MultiValueMap<String, String> saveForm = new LinkedMultiValueMap<>();
            saveForm.add("upload_results", uploadBody.toString());
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                saveForm.add("guid", idempotencyKey);
            }
            saveForm.add("access_token", token(ctx));
            saveForm.add("v", apiVersion);
            acquire(ctx, saveMethod);
            JsonNode saveBody = restClient
                    .post()
                    .uri("/method/" + saveMethod)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(saveForm)
                    .retrieve()
                    .body(JsonNode.class);
            return parseStorySave(saveBody, ctx.externalId(), ctx);
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw new SocialApiException(
                    ErrorClass.UNKNOWN_OUTCOME, "VK story call interrupted: " + ex.getMessage(), null, null, ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK story transport error: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public Optional<PublishResult> findExisting(ChannelContext ctx, String idempotencyKey, PostVariantContent content) {
        PublishReconciliation reconciliation = reconcile(ctx, idempotencyKey, content);
        if (reconciliation.status() == PublishReconciliation.Status.CONFIRMED && reconciliation.result() != null) {
            return Optional.of(reconciliation.result());
        }
        return Optional.empty();
    }

    @Override
    public PublishReconciliation reconcile(ChannelContext ctx, String idempotencyKey, PostVariantContent content) {
        if (reconciliationMode == ReconciliationMode.EMULATOR) {
            return VkEmulatorReconciliation.reconcile(restClient, ctx, idempotencyKey, false);
        }
        return reconcileOnWall(ctx, idempotencyKey, content);
    }

    @Override
    public Optional<PublishResult> findExistingStory(
            ChannelContext ctx, String idempotencyKey, PostVariantContent content) {
        if (reconciliationMode == ReconciliationMode.EMULATOR) {
            return VkEmulatorReconciliation.find(restClient, ctx, idempotencyKey, true);
        }
        // Stories are short-lived; without a control index we cannot safely match — return empty
        // and rely on guid on re-upload where VK supports it.
        return Optional.empty();
    }

    @Override
    public void deleteStory(ChannelContext ctx, String remoteStoryId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("story_id", remoteStoryId);
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "stories.delete");
            JsonNode body = restClient
                    .post()
                    .uri("/method/stories.delete")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "stories.delete", ctx);
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status == 404) {
                return;
            }
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK story delete failed: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public RemoteMediaRef uploadMedia(ChannelContext ctx, MediaAssetRef asset) {
        if (asset == null) {
            throw new SocialApiException(ErrorClass.PERMANENT, "VK uploadMedia requires asset");
        }
        String kind = normalizeKind(asset.kind(), asset.mime());
        return switch (kind) {
            case "clip" -> uploadClip(ctx, asset);
            case "video" -> uploadVideo(ctx, asset, kind);
            case "doc" -> uploadDoc(ctx, asset);
            default -> uploadPhoto(ctx, asset);
        };
    }

    @Override
    public String resolveBirthdays(ChannelContext ctx, Instant at, String timezone) {
        ZoneId zone;
        try {
            zone = timezone == null || timezone.isBlank() ? ZoneId.of("Europe/Moscow") : ZoneId.of(timezone.trim());
        } catch (Exception ex) {
            zone = ZoneId.of("Europe/Moscow");
        }
        LocalDate today = (at == null ? Instant.now() : at).atZone(zone).toLocalDate();
        List<String> names = new ArrayList<>();
        int offset = 0;
        int pageSize = 1000;
        int guard = 0;
        while (guard++ < 50) {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("group_id", stripMinus(ctx.externalId()));
            form.add("sort", "id_asc");
            form.add("offset", String.valueOf(offset));
            form.add("count", String.valueOf(pageSize));
            form.add("fields", "bdate,first_name,last_name");
            form.add("access_token", token(ctx));
            form.add("v", apiVersion);
            try {
                acquire(ctx, "groups.getMembers");
                JsonNode body = restClient
                        .post()
                        .uri("/method/groups.getMembers")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(JsonNode.class);
                assertNoVkErrorForBirthdays(body);
                JsonNode response = body.path("response");
                JsonNode items = response.path("items");
                if (!items.isArray() || items.isEmpty()) {
                    break;
                }
                for (JsonNode item : items) {
                    String bdate = item.path("bdate").asText(null);
                    if (!isBirthdayToday(bdate, today)) {
                        continue;
                    }
                    String first = item.path("first_name").asText("").trim();
                    String last = item.path("last_name").asText("").trim();
                    String display = (first + " " + last).trim();
                    if (!display.isEmpty()) {
                        names.add(display);
                    }
                }
                int count = response.path("count").asInt(items.size());
                offset += items.size();
                if (offset >= count || items.size() < pageSize) {
                    break;
                }
            } catch (SocialApiException ex) {
                throw ex;
            } catch (RestClientResponseException ex) {
                throw mapHttpError(ex);
            } catch (RestClientException ex) {
                throw new SocialApiException(
                        ErrorClass.RETRYABLE, "VK groups.getMembers failed: " + ex.getMessage(), null, null, ex);
            }
        }
        return formatBirthdays(names);
    }

    static boolean isBirthdayToday(String bdate, LocalDate today) {
        if (bdate == null || bdate.isBlank() || today == null) {
            return false;
        }
        String[] parts = bdate.trim().split("\\.");
        if (parts.length < 2) {
            return false;
        }
        try {
            int day = Integer.parseInt(parts[0]);
            int month = Integer.parseInt(parts[1]);
            return today.getDayOfMonth() == day && today.getMonthValue() == month;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    static String formatBirthdays(List<String> displayNames) {
        if (displayNames == null || displayNames.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String name : displayNames) {
            if (name == null || name.isBlank()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(name.trim());
        }
        return sb.toString();
    }

    @Override
    public void delete(ChannelContext ctx, String remotePostId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("post_id", remotePostId);
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.delete");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.delete")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "wall.delete", ctx);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK delete failed: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public Optional<Long> fetchImpressions(ChannelContext ctx, String remotePostId) {
        if (remotePostId == null || remotePostId.isBlank()) {
            return Optional.empty();
        }
        String posts = ctx.externalId() + "_" + remotePostId;
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("posts", posts);
        form.add("extended", "0");
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.getById");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.getById")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "wall.getById", ctx);
            JsonNode items = body.path("response");
            if (items.isObject()) {
                items = items.path("items");
            }
            if (!items.isArray() || items.isEmpty()) {
                return Optional.empty();
            }
            long views = items.get(0).path("views").path("count").asLong(-1);
            return views >= 0 ? Optional.of(views) : Optional.empty();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Long> fetchStoryImpressions(ChannelContext ctx, String remoteStoryId) {
        if (remoteStoryId == null || remoteStoryId.isBlank()) {
            return Optional.empty();
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("story_ids", remoteStoryId.contains("_") ? remoteStoryId : ctx.externalId() + "_" + remoteStoryId);
        form.add("extended", "0");
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "stories.getById");
            JsonNode body = restClient
                    .post()
                    .uri("/method/stories.getById")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "stories.getById", ctx);
            JsonNode items = body.path("response").path("items");
            if (!items.isArray() || items.isEmpty()) {
                return Optional.empty();
            }
            JsonNode story = items.get(0);
            long views = story.path("views").asLong(-1);
            if (views < 0) {
                views = story.path("viewers_count").asLong(-1);
            }
            return views >= 0 ? Optional.of(views) : Optional.empty();
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    @Override
    public void pin(ChannelContext ctx, String remotePostId, boolean pinned) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("post_id", remotePostId);
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        String method = pinned ? "wall.pin" : "wall.unpin";
        try {
            acquire(ctx, method);
            JsonNode body = restClient
                    .post()
                    .uri("/method/" + method)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, method, ctx);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK " + method + " failed: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public void comment(ChannelContext ctx, String remotePostId, String text) {
        comment(ctx, remotePostId, text, List.of());
    }

    @Override
    public void comment(ChannelContext ctx, String remotePostId, String text, List<String> attachments) {
        comment(ctx, remotePostId, text, attachments, null);
    }

    @Override
    public void comment(ChannelContext ctx, String remotePostId, String text, List<String> attachments, String guid) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("post_id", remotePostId);
        if (VkWallPostGate.postFromGroup(ctx.externalId(), ctx.channelType())) {
            form.add("from_group", stripMinus(ctx.externalId()));
        }
        form.add("message", text == null ? "" : text);
        if (attachments != null && !attachments.isEmpty()) {
            form.add("attachments", String.join(",", attachments));
        }
        if (guid != null && !guid.isBlank()) {
            form.add("guid", guid);
        }
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.createComment");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.createComment")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "wall.createComment", ctx);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK wall.createComment failed: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public Optional<TokenSet> refreshToken(TokenRefreshRequest request) {
        if (request == null
                || request.refreshToken() == null
                || request.refreshToken().isBlank()) {
            return Optional.empty();
        }
        String state = request.state() == null || request.state().isBlank() ? VkOAuthState.random() : request.state();
        String client = request.clientId() == null || request.clientId().isBlank() ? clientId : request.clientId();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", request.refreshToken());
        form.add("client_id", client == null ? "" : client);
        form.add("device_id", request.deviceId() == null ? "" : request.deviceId());
        form.add("state", state);
        try {
            JsonNode body = absoluteClient
                    .post()
                    .uri(URI.create(tokenUrl))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || !body.has("access_token")) {
                return Optional.empty();
            }
            String echoed = body.path("state").asText("");
            if (!echoed.equals(state)) {
                throw new SocialApiException(ErrorClass.AUTH, "VK ID refresh state mismatch", null, null, null);
            }
            String access = body.path("access_token").asText(null);
            String refresh = body.path("refresh_token").asText(request.refreshToken());
            Instant expiresAt = null;
            if (body.has("expires_in")) {
                expiresAt = Instant.now().plusSeconds(body.path("expires_in").asLong());
            }
            return Optional.of(new TokenSet(access, refresh, expiresAt));
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK token refresh failed: " + ex.getMessage(), null, null, ex);
        }
    }

    @Override
    public ErrorClass classifyError(Throwable error) {
        if (error instanceof SocialApiException social) {
            return social.errorClass();
        }
        if (error instanceof RestClientResponseException http) {
            ErrorClass fromBody = classifyVkErrorBody(responseBody(http));
            if (fromBody != null) {
                return fromBody;
            }
            int status = http.getStatusCode().value();
            if (status == 429) {
                return ErrorClass.RATE_LIMITED;
            }
            if (status == 401 || status == 403) {
                return ErrorClass.AUTH;
            }
            if (status >= 500) {
                return ErrorClass.RETRYABLE;
            }
            if (status == 499) {
                return ErrorClass.UNKNOWN_OUTCOME;
            }
            return ErrorClass.PERMANENT;
        }
        if (error instanceof ResourceAccessException) {
            return ErrorClass.UNKNOWN_OUTCOME;
        }
        if (error instanceof RestClientException) {
            return ErrorClass.RETRYABLE;
        }
        return ErrorClass.RETRYABLE;
    }

    private List<String> uploadPendingMedia(ChannelContext ctx, PostVariantContent content) {
        List<MediaAssetRef> media = PostVariantMeta.media(content == null ? Map.of() : content.meta());
        if (media.isEmpty()) {
            return List.of();
        }
        List<String> refs = new ArrayList<>();
        for (MediaAssetRef asset : media) {
            RemoteMediaRef remote = uploadMedia(ctx, asset);
            if (remote != null && remote.attachmentId() != null) {
                refs.add(remote.attachmentId());
            }
        }
        return refs;
    }

    private RemoteMediaRef uploadPhoto(ChannelContext ctx, MediaAssetRef asset) {
        byte[] bytes = requireBytes(asset, PHOTO_MAX_BYTES, "photo");
        try {
            MultiValueMap<String, String> serverForm = new LinkedMultiValueMap<>();
            serverForm.add("group_id", stripMinus(ctx.externalId()));
            serverForm.add("access_token", token(ctx));
            serverForm.add("v", apiVersion);
            acquire(ctx, "photos.getWallUploadServer");
            JsonNode serverBody = restClient
                    .post()
                    .uri("/method/photos.getWallUploadServer")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(serverForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(serverBody, "photos.getWallUploadServer", ctx);
            String uploadUrl = serverBody.path("response").path("upload_url").asText(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new SocialApiException(ErrorClass.RETRYABLE, "VK missing upload_url");
            }

            String filename = asset.id() == null ? "photo.jpg" : asset.id() + extensionForMime(asset.mime(), ".jpg");
            String mime = asset.mime() == null ? "image/jpeg" : asset.mime();
            MultipartBodyBuilder multipart = new MultipartBodyBuilder();
            multipart
                    .part("photo", new ByteArrayResource(bytes) {
                        @Override
                        public String getFilename() {
                            return filename;
                        }
                    })
                    .contentType(MediaType.parseMediaType(mime));

            JsonNode uploadBody = absoluteClient
                    .post()
                    .uri(URI.create(uploadUrl))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart.build())
                    .retrieve()
                    .body(JsonNode.class);
            VkUploadResponses.requirePhotoUpload(uploadBody);

            MultiValueMap<String, String> saveForm = new LinkedMultiValueMap<>();
            saveForm.add("group_id", stripMinus(ctx.externalId()));
            saveForm.add("photo", VkUploadResponses.photoField(uploadBody));
            saveForm.add("server", VkUploadResponses.serverField(uploadBody));
            saveForm.add("hash", VkUploadResponses.hashField(uploadBody));
            saveForm.add("access_token", token(ctx));
            saveForm.add("v", apiVersion);
            acquire(ctx, "photos.saveWallPhoto");
            JsonNode saveBody = restClient
                    .post()
                    .uri("/method/photos.saveWallPhoto")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(saveForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(saveBody, "photos.saveWallPhoto", ctx);
            JsonNode photo = VkUploadResponses.requireSavedPhoto(saveBody);
            long ownerId = photo.path("owner_id").asLong(0);
            long photoId = photo.path("id").asLong(0);
            return new RemoteMediaRef("photo" + ownerId + "_" + photoId, "photo");
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK upload failed: " + ex.getMessage(), null, null, ex);
        }
    }

    /**
     * BE-29: upload via {@code shortVideo.create} + multipart + {@code shortVideo.publish}. When the
     * method is unavailable for the app/token, fails with a clear {@code vk_clips_unavailable} error.
     */
    private RemoteMediaRef uploadClip(ChannelContext ctx, MediaAssetRef asset) {
        byte[] bytes = requireBytes(asset, 0, "clip");
        try {
            MultiValueMap<String, String> createForm = new LinkedMultiValueMap<>();
            createForm.add("group_id", stripMinus(ctx.externalId()));
            createForm.add("file_size", String.valueOf(bytes.length));
            createForm.add("wallpost", "0");
            createForm.add("access_token", token(ctx));
            createForm.add("v", apiVersion);
            acquire(ctx, "shortVideo.create");
            JsonNode createBody = restClient
                    .post()
                    .uri("/method/shortVideo.create")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(createForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkErrorForClips(createBody);
            JsonNode response = createBody.path("response");
            String uploadUrl = response.path("upload_url").asText(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new SocialApiException(ErrorClass.RETRYABLE, "VK shortVideo missing upload_url");
            }
            String filename = asset.id() == null ? "clip.mp4" : asset.id() + ".mp4";
            String mime = asset.mime() == null ? "video/mp4" : asset.mime();
            MultipartBodyBuilder multipart = new MultipartBodyBuilder();
            multipart
                    .part("file", new ByteArrayResource(bytes) {
                        @Override
                        public String getFilename() {
                            return filename;
                        }
                    })
                    .contentType(MediaType.parseMediaType(mime));
            JsonNode uploadBody = absoluteClient
                    .post()
                    .uri(URI.create(uploadUrl))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart.build())
                    .retrieve()
                    .body(JsonNode.class);
            long[] clipIds = VkUploadResponses.requireClipUpload(uploadBody, response);
            long ownerId = clipIds[0];
            long videoId = clipIds[1];
            MultiValueMap<String, String> publishForm = new LinkedMultiValueMap<>();
            publishForm.add("owner_id", String.valueOf(ownerId));
            publishForm.add("video_id", String.valueOf(videoId));
            publishForm.add("license_agree", "1");
            publishForm.add("wallpost", "0");
            publishForm.add("access_token", token(ctx));
            publishForm.add("v", apiVersion);
            acquire(ctx, "shortVideo.publish");
            JsonNode publishBody = restClient
                    .post()
                    .uri("/method/shortVideo.publish")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(publishForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkErrorForClips(publishBody);
            return new RemoteMediaRef("video" + ownerId + "_" + videoId, "clip");
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK clip upload failed: " + ex.getMessage(), null, null, ex);
        }
    }

    private RemoteMediaRef uploadVideo(ChannelContext ctx, MediaAssetRef asset, String kind) {
        byte[] bytes = requireBytes(asset, 0, kind);
        try {
            MultiValueMap<String, String> saveForm = new LinkedMultiValueMap<>();
            saveForm.add("group_id", stripMinus(ctx.externalId()));
            saveForm.add("name", asset.id() == null ? "video" : asset.id());
            saveForm.add("wallpost", "0");
            saveForm.add("access_token", token(ctx));
            saveForm.add("v", apiVersion);
            acquire(ctx, "video.save");
            JsonNode saveBody = restClient
                    .post()
                    .uri("/method/video.save")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(saveForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(saveBody, "video.save", ctx);
            JsonNode response = saveBody.path("response");
            String uploadUrl = response.path("upload_url").asText(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new SocialApiException(ErrorClass.RETRYABLE, "VK video missing upload_url");
            }
            String filename = asset.id() == null ? "video.mp4" : asset.id() + ".mp4";
            String mime = asset.mime() == null ? "video/mp4" : asset.mime();
            MultipartBodyBuilder multipart = new MultipartBodyBuilder();
            multipart
                    .part("video_file", new ByteArrayResource(bytes) {
                        @Override
                        public String getFilename() {
                            return filename;
                        }
                    })
                    .contentType(MediaType.parseMediaType(mime));
            JsonNode uploadBody = absoluteClient
                    .post()
                    .uri(URI.create(uploadUrl))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart.build())
                    .retrieve()
                    .body(JsonNode.class);
            VkUploadResponses.requireVideoUpload(uploadBody, response);
            long ownerId = uploadBody.path("owner_id").asLong(0);
            long videoId =
                    uploadBody.path("video_id").asLong(uploadBody.path("vid").asLong(0));
            return new RemoteMediaRef("video" + ownerId + "_" + videoId, kind);
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK video upload failed: " + ex.getMessage(), null, null, ex);
        }
    }

    private RemoteMediaRef uploadDoc(ChannelContext ctx, MediaAssetRef asset) {
        byte[] bytes = requireBytes(asset, 0, "doc");
        try {
            MultiValueMap<String, String> serverForm = new LinkedMultiValueMap<>();
            serverForm.add("group_id", stripMinus(ctx.externalId()));
            serverForm.add("access_token", token(ctx));
            serverForm.add("v", apiVersion);
            acquire(ctx, "docs.getWallUploadServer");
            JsonNode serverBody = restClient
                    .post()
                    .uri("/method/docs.getWallUploadServer")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(serverForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(serverBody, "docs.getWallUploadServer", ctx);
            String uploadUrl = serverBody.path("response").path("upload_url").asText(null);
            if (uploadUrl == null || uploadUrl.isBlank()) {
                throw new SocialApiException(ErrorClass.RETRYABLE, "VK docs missing upload_url");
            }
            String filename = asset.id() == null ? "file.bin" : asset.id() + extensionForMime(asset.mime(), ".bin");
            String mime = asset.mime() == null ? "application/octet-stream" : asset.mime();
            MultipartBodyBuilder multipart = new MultipartBodyBuilder();
            multipart
                    .part("file", new ByteArrayResource(bytes) {
                        @Override
                        public String getFilename() {
                            return filename;
                        }
                    })
                    .contentType(MediaType.parseMediaType(mime));
            JsonNode uploadBody = absoluteClient
                    .post()
                    .uri(URI.create(uploadUrl))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(multipart.build())
                    .retrieve()
                    .body(JsonNode.class);
            String uploadedFile = VkUploadResponses.requireDocFile(uploadBody);
            MultiValueMap<String, String> saveForm = new LinkedMultiValueMap<>();
            saveForm.add("file", uploadedFile);
            saveForm.add("title", filename);
            saveForm.add("access_token", token(ctx));
            saveForm.add("v", apiVersion);
            acquire(ctx, "docs.save");
            JsonNode saveBody = restClient
                    .post()
                    .uri("/method/docs.save")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(saveForm)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(saveBody, "docs.save", ctx);
            JsonNode doc = saveBody.path("response").path("doc");
            if (doc.isMissingNode() || doc.isNull()) {
                doc = saveBody.path("response");
            }
            long ownerId = doc.path("owner_id").asLong(0);
            long docId = doc.path("id").asLong(0);
            if (ownerId == 0 || docId == 0) {
                throw new SocialApiException(
                        ErrorClass.PERMANENT,
                        "VK docs.save: нет id или owner_id",
                        null,
                        null,
                        null,
                        null,
                        "docs.save",
                        null,
                        "vk_denied:docs.save");
            }
            return new RemoteMediaRef("doc" + ownerId + "_" + docId, "doc");
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK doc upload failed: " + ex.getMessage(), null, null, ex);
        }
    }

    private String createPoll(ChannelContext ctx, Map<?, ?> poll) {
        Object question = poll.get("question");
        Object answersRaw = poll.get("answers");
        if (question == null || answersRaw == null) {
            return null;
        }
        try {
            ArrayNode answers = objectMapper.createArrayNode();
            if (answersRaw instanceof List<?> list) {
                for (Object item : list) {
                    ObjectNode ans = objectMapper.createObjectNode();
                    ans.put("text", String.valueOf(item));
                    answers.add(ans);
                }
            }
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("owner_id", ctx.externalId());
            form.add("question", String.valueOf(question));
            form.add("add_answers", answers.toString());
            if (Boolean.TRUE.equals(poll.get("anonymous")) || "true".equals(String.valueOf(poll.get("anonymous")))) {
                form.add("is_anonymous", "1");
            }
            if (Boolean.TRUE.equals(poll.get("multiple")) || "true".equals(String.valueOf(poll.get("multiple")))) {
                form.add("is_multiple", "1");
            }
            form.add("access_token", token(ctx));
            form.add("v", apiVersion);
            acquire(ctx, "polls.create");
            JsonNode body = restClient
                    .post()
                    .uri("/method/polls.create")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "polls.create", ctx);
            JsonNode response = body.path("response");
            long ownerId = response.path("owner_id").asLong(Long.parseLong(ctx.externalId()));
            long pollId = response.path("id").asLong(0);
            return "poll" + ownerId + "_" + pollId;
        } catch (SocialApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK polls.create failed: " + ex.getMessage(), null, null, ex);
        }
    }

    /**
     * Confirmed only by a fingerprint marker or a repost object id. Equal text inside the time window
     * is inconclusive: it does not prove this publish succeeded, and it does not prove the post is absent.
     * A failed {@code wall.get} is inconclusive as well.
     */
    private PublishReconciliation reconcileOnWall(
            ChannelContext ctx, String idempotencyKey, PostVariantContent content) {
        String fingerprint = fingerprintOf(idempotencyKey, content);
        String repostObject = repostObjectOf(content);
        Instant now = Instant.now();
        boolean ambiguous = false;
        try {
            for (String filter : List.of("all", "postponed")) {
                JsonNode items = wallItems(ctx, filter);
                if (items == null) {
                    return PublishReconciliation.inconclusive();
                }
                if (!items.isArray()) {
                    continue;
                }
                for (JsonNode item : items) {
                    WallMatch match = matchWallItem(item, content, fingerprint, repostObject, now);
                    if (match == WallMatch.CONFIRMED) {
                        String postId = item.path("id").asText(null);
                        if (postId != null) {
                            return PublishReconciliation.confirmed(
                                    new PublishResult(postId, remoteUrl(ctx.externalId(), postId)));
                        }
                    }
                    if (match == WallMatch.AMBIGUOUS) {
                        ambiguous = true;
                    }
                }
            }
        } catch (RuntimeException ex) {
            return PublishReconciliation.inconclusive();
        }
        if (ambiguous) {
            return PublishReconciliation.inconclusive();
        }
        return PublishReconciliation.notFound();
    }

    /** wall.repost has no guid. A retry matches the already published item by copy_history. */
    private Optional<PublishResult> findExistingRepost(ChannelContext ctx, String object) {
        PublishReconciliation reconciliation = reconcileOnWall(ctx, null, repostContent(object));
        if (reconciliation.status() == PublishReconciliation.Status.INCONCLUSIVE) {
            throw new SocialApiException(
                    ErrorClass.UNKNOWN_OUTCOME, "VK wall.get could not confirm whether the repost exists");
        }
        if (reconciliation.status() == PublishReconciliation.Status.CONFIRMED && reconciliation.result() != null) {
            return Optional.of(reconciliation.result());
        }
        return Optional.empty();
    }

    private static PostVariantContent repostContent(String object) {
        return new PostVariantContent(
                "",
                null,
                null,
                null,
                null,
                Map.of(PostVariantMeta.OPTIONS, Map.of("repost", Map.of("object", object))));
    }

    private JsonNode wallItems(ChannelContext ctx, String filter) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("count", String.valueOf(findExistingScanLimit));
        form.add("filter", filter);
        form.add("extended", "0");
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        acquire(ctx, "wall.get");
        JsonNode body = restClient
                .post()
                .uri("/method/wall.get")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        assertNoVkError(body, "wall.get", ctx);
        return body.path("response").path("items");
    }

    private enum WallMatch {
        CONFIRMED,
        AMBIGUOUS,
        NONE
    }

    private WallMatch matchWallItem(
            JsonNode item, PostVariantContent content, String fingerprint, String repostObject, Instant now) {
        if (matchesRepost(item, repostObject)) {
            return WallMatch.CONFIRMED;
        }
        String text = item.path("text").asText("");
        if (fingerprint != null && !fingerprint.isBlank() && text.contains(fingerprintMarker(fingerprint))) {
            return WallMatch.CONFIRMED;
        }
        String expected = content == null || content.text() == null ? "" : content.text();
        if (expected.isBlank() || !expected.equals(text)) {
            return WallMatch.NONE;
        }
        long date = item.path("date").asLong(0);
        if (date <= 0) {
            return WallMatch.AMBIGUOUS;
        }
        Instant published = Instant.ofEpochSecond(date);
        long delta = Math.abs(Duration.between(published, now).toSeconds());
        return delta <= findExistingTimeWindowSeconds ? WallMatch.AMBIGUOUS : WallMatch.NONE;
    }

    private static String repostObjectOf(PostVariantContent content) {
        Map<String, Object> options = PostVariantMeta.options(content == null ? Map.of() : content.meta());
        if (options.get("repost") instanceof Map<?, ?> repost) {
            Object object = repost.get("object");
            if (object != null && !String.valueOf(object).isBlank()) {
                return String.valueOf(object);
            }
        }
        return null;
    }

    private static boolean matchesRepost(JsonNode item, String object) {
        if (object == null || object.isBlank() || item == null) {
            return false;
        }
        JsonNode history = item.path("copy_history");
        if (!history.isArray()) {
            return false;
        }
        for (JsonNode entry : history) {
            if (object.equals(entry.path("object").asText(""))) {
                return true;
            }
            long owner = entry.path("owner_id").asLong(0);
            long id = entry.path("id").asLong(0);
            if (id != 0 && object.equals("wall" + owner + "_" + id)) {
                return true;
            }
        }
        return false;
    }

    private static void applyWallPostOptions(MultiValueMap<String, String> form, Map<String, Object> options) {
        if (truthy(options.get("signed"))) {
            form.add("signed", "1");
        }
        if (truthy(options.get("mute"))) {
            form.add("mute_notifications", "1");
        }
        if (truthy(options.get("closeComments"))) {
            form.add("close_comments", "1");
        }
        Object copyright = options.get("copyrightUrl");
        if (copyright != null && !String.valueOf(copyright).isBlank()) {
            form.add("copyright", String.valueOf(copyright));
        }
        Object geo = options.get("geo");
        if (geo instanceof Map<?, ?> geoMap) {
            Object lat = geoMap.get("lat");
            Object lng = geoMap.containsKey("long") ? geoMap.get("long") : geoMap.get("lng");
            if (lat != null && lng != null) {
                form.add("lat", String.valueOf(lat));
                form.add("long", String.valueOf(lng));
            }
        }
        Object donut = options.get("donutDays");
        if (donut instanceof Number n && n.intValue() > 0) {
            form.add("donut_paid_duration", String.valueOf(n.intValue()));
        } else if (donut != null) {
            try {
                int days = Integer.parseInt(String.valueOf(donut));
                if (days > 0) {
                    form.add("donut_paid_duration", String.valueOf(days));
                }
            } catch (NumberFormatException ignored) {
                // ignore
            }
        }
        Object mode = options.get("primaryAttachmentsMode");
        if (mode == null) {
            mode = options.get("carouselMode");
        }
        if (mode != null) {
            String normalized = String.valueOf(mode).trim().toLowerCase(Locale.ROOT);
            if ("carousel".equals(normalized) || "grid".equals(normalized)) {
                form.add("primary_attachments_mode", normalized);
            }
        }
        // Ordinary scheduled posts stay on the Posts scheduler. Grabber postponed modes opt in
        // explicitly via options.vkPublishDate (VK native publish_date, at most 7 days ahead).
        addPublishDate(form, options);
    }

    private PublishResult publishRepost(ChannelContext ctx, PostVariantContent content, Map<?, ?> repost) {
        Object object = repost.get("object");
        if (object == null
                || String.valueOf(object).isBlank()
                || !String.valueOf(object).startsWith("wall")) {
            throw new SocialApiException(ErrorClass.PERMANENT, "VK wall.repost requires object=wall{ownerId}_{postId}");
        }
        Object message = repost.get("message");
        if (message == null && content != null) {
            message = content.text();
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("object", String.valueOf(object));
        form.add("group_id", stripMinus(ctx.externalId()));
        if (message != null && !String.valueOf(message).isBlank()) {
            form.add("message", String.valueOf(message));
        }
        // guid and publish_date belong to wall.post. wall.repost retries match copy_history.
        Optional<PublishResult> existing = findExistingRepost(ctx, String.valueOf(object));
        if (existing.isPresent()) {
            return existing.get();
        }
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.repost");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.repost")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            return parseWallPost(body, "-" + stripMinus(ctx.externalId()), "wall.repost", ctx);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw new SocialApiException(
                    ErrorClass.UNKNOWN_OUTCOME, "VK call interrupted: " + ex.getMessage(), null, null, ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK transport error: " + ex.getMessage(), null, null, ex);
        }
    }

    private static void addPublishDate(MultiValueMap<String, String> form, Map<String, Object> options) {
        Object raw = options.get("vkPublishDate");
        if (raw == null) {
            return;
        }
        long epoch;
        if (raw instanceof Number n) {
            epoch = n.longValue();
        } else {
            try {
                epoch = Long.parseLong(String.valueOf(raw).trim());
            } catch (NumberFormatException ex) {
                throw new SocialApiException(ErrorClass.PERMANENT, "vkPublishDate must be a unix timestamp");
            }
        }
        long now = Instant.now().getEpochSecond();
        long max = now + 7L * 24 * 3600;
        if (epoch <= now) {
            throw new SocialApiException(ErrorClass.PERMANENT, "VK publish_date must be in the future");
        }
        if (epoch > max) {
            throw new SocialApiException(ErrorClass.PERMANENT, "VK publish_date must be within 7 days");
        }
        form.add("publish_date", String.valueOf(epoch));
    }

    private void rejectUnsupportedOptions(Map<String, Object> options) {
        Object coOwners = options.get("coOwnerIds");
        if (coOwners instanceof List<?> list && !list.isEmpty()) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT,
                    "VK wall.post does not support co-owners (capability coOwners=false); remove coOwnerIds");
        }
    }

    private void applyActionButton(MultiValueMap<String, String> form, Map<String, Object> options) {
        Object actionButton = options.get("actionButton");
        if (!(actionButton instanceof Map<?, ?> map) || map.isEmpty()) {
            return;
        }
        try {
            form.add("action_button", objectMapper.writeValueAsString(documentedActionButton(map)));
        } catch (Exception ex) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT, "VK action_button is not valid JSON: " + ex.getMessage(), null, null, ex);
        }
    }

    /** Documented open_url button: {@code {title, action:{type, url}}}. Flat editor maps are nested. */
    private static Map<String, Object> documentedActionButton(Map<?, ?> map) {
        Object nested = map.get("action");
        if (nested instanceof Map<?, ?> action) {
            Map<String, Object> actionOut = new LinkedHashMap<>();
            action.forEach((key, value) -> {
                if (key != null && value != null) {
                    actionOut.put(String.valueOf(key), value);
                }
            });
            Map<String, Object> out = new LinkedHashMap<>();
            if (map.get("title") != null) {
                out.put("title", map.get("title"));
            }
            out.put("action", actionOut);
            return out;
        }
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("type", map.get("type") == null ? "open_url" : map.get("type"));
        if (map.get("url") != null) {
            action.put("url", map.get("url"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (map.get("title") != null) {
            out.put("title", map.get("title"));
        }
        out.put("action", action);
        return out;
    }

    private void closeComments(ChannelContext ctx, String remotePostId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("owner_id", ctx.externalId());
        form.add("post_id", remotePostId);
        form.add("access_token", token(ctx));
        form.add("v", apiVersion);
        try {
            acquire(ctx, "wall.closeComments");
            JsonNode body = restClient
                    .post()
                    .uri("/method/wall.closeComments")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            assertNoVkError(body, "wall.closeComments", ctx);
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (RestClientException ex) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK wall.closeComments failed: " + ex.getMessage(), null, null, ex);
        }
    }

    private PublishResult parseWallPost(JsonNode body, String ownerId, String method, ChannelContext ctx) {
        assertNoVkError(body, method, ctx);
        JsonNode response = body.path("response");
        String postId = response.path("post_id").asText(null);
        if (postId == null) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK missing post_id");
        }
        return new PublishResult(postId, remoteUrl(ownerId, postId));
    }

    private PublishResult parseStorySave(JsonNode body, String ownerId, ChannelContext ctx) {
        assertNoVkError(body, "stories.save", ctx);
        JsonNode response = body.path("response");
        JsonNode items = response.path("items");
        String storyId = null;
        if (items.isArray() && !items.isEmpty()) {
            storyId = items.get(0).path("id").asText(null);
            if (storyId == null) {
                storyId = items.get(0).path("story_id").asText(null);
            }
        }
        if (storyId == null) {
            storyId = response.path("story_id").asText(null);
        }
        if (storyId == null) {
            storyId = response.path("id").asText(null);
        }
        if (storyId == null) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK missing story_id");
        }
        return new PublishResult(storyId, storyUrl(ownerId, storyId));
    }

    private void acquire(ChannelContext ctx, String method) {
        throttle.beforeMethod(ctx, method);
    }

    private void assertNoVkError(JsonNode body, String method, ChannelContext ctx) {
        if (body == null) {
            throw new SocialApiException(
                    ErrorClass.RETRYABLE, "VK empty response", null, null, null, null, method, null, "retryable");
        }
        JsonNode error = body.get("error");
        if (error == null || error.isNull()) {
            return;
        }
        int code = error.path("error_code").asInt(0);
        String msg = VkFailureLog.redact(error.path("error_msg").asText("VK error " + code));
        String subcode =
                error.hasNonNull("error_subcode") ? error.get("error_subcode").asText() : null;
        String paramKeys = requestParamKeys(error);
        Integer tokenVersion = ctx == null ? null : ctx.tokenVersion();
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                method, code, subcode, msg, ctx == null ? java.util.Set.of() : ctx.grantedScopes(), tokenVersion);
        VkFailureLog.warn(log, method, code, subcode, msg, paramKeys);
        if (throttle instanceof VkApiCallThrottle vkThrottle) {
            vkThrottle.penalizeIfHardCooldown(ctx, code);
        }
        throw new SocialApiException(
                decision.errorClass(),
                wallPostProfileTypeMessage(method, code, ctx, msg),
                null,
                retryAfterFor(code),
                null,
                Integer.toString(code),
                method,
                subcode,
                decision.reasonCode(),
                tokenVersion);
    }

    /**
     * VK {@code 1051} is a personal-page denial only for {@code owner_id > 0}. Community walls keep
     * a reconnect message so a lost {@code wall} scope is not reported as a profile restriction.
     */
    private static String wallPostProfileTypeMessage(String method, int code, ChannelContext ctx, String fallback) {
        if (code != 1051 || method == null || !"wall.post".equals(method)) {
            return fallback;
        }
        return VkWallPostGate.profileTypeErrorMessage(
                ctx == null ? null : ctx.externalId(), ctx == null ? null : ctx.channelType());
    }

    /** Names of {@code request_params} only. Values are omitted because they include the token. */
    static String requestParamKeys(JsonNode error) {
        JsonNode params = error == null ? null : error.get("request_params");
        if (params == null || !params.isArray() || params.isEmpty()) {
            return "";
        }
        StringBuilder keys = new StringBuilder();
        for (JsonNode param : params) {
            String key = param.path("key").asText("");
            if (key.isBlank() || "access_token".equalsIgnoreCase(key)) {
                continue;
            }
            if (!keys.isEmpty()) {
                keys.append(',');
            }
            keys.append(key);
        }
        return keys.toString();
    }

    /** A read-only observation. Even ALLOWED does not prove wall.post or attachment access. */
    public enum GroupPostAccess {
        ALLOWED,
        DENIED,
        AUTH_REJECTED,
        UNKNOWN
    }

    public GroupPostAccess inspectGroupAccess(ChannelContext ctx) {
        if (ctx == null
                || ctx.accessToken() == null
                || ctx.accessToken().isBlank()
                || ctx.externalId() == null
                || !ctx.externalId().matches("-[1-9][0-9]*")) return GroupPostAccess.UNKNOWN;
        String group = ctx.externalId().substring(1);
        String method = "groups.getById";
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("group_id", group);
        form.add("fields", "can_post");
        form.add("access_token", ctx.accessToken());
        form.add("v", apiVersion);
        try {
            acquire(ctx, method);
            JsonNode body = restClient
                    .post()
                    .uri("/method/groups.getById")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null) return GroupPostAccess.UNKNOWN;
            assertNoVkError(body, method, ctx);
            JsonNode groups = body.path("response");
            if (groups.isObject()) groups = groups.path("groups");
            if (!groups.isArray()
                    || groups.size() != 1
                    || !group.equals(groups.get(0).path("id").asText())) return GroupPostAccess.UNKNOWN;
            JsonNode value = groups.get(0).path("can_post");
            if (!value.isIntegralNumber()) return GroupPostAccess.UNKNOWN;
            return switch (value.asText()) {
                case "1" -> GroupPostAccess.ALLOWED;
                case "0" -> GroupPostAccess.DENIED;
                default -> GroupPostAccess.UNKNOWN;
            };
        } catch (SocialApiException e) {
            return "5".equals(e.providerCode().orElse(null)) ? GroupPostAccess.AUTH_REJECTED : GroupPostAccess.UNKNOWN;
        } catch (org.springframework.web.client.RestClientException e) {
            return GroupPostAccess.UNKNOWN;
        }
    }

    private void rejectUnpostable(ChannelContext ctx, String method) {
        String required = VkErrorPolicy.requiredScope(method);
        if (ctx != null
                && "wall".equals(required)
                && ctx.grantedScopes() != null
                && !ctx.grantedScopes().isEmpty()
                && !VkErrorPolicy.hasScope(ctx.grantedScopes(), "wall")) {
            throw new SocialApiException(
                    ErrorClass.PERMISSION,
                    "VK token is missing required scope wall",
                    null,
                    null,
                    null,
                    null,
                    method,
                    null,
                    "missing_scope:wall",
                    ctx.tokenVersion());
        }
        if (ctx == null
                || !VkWallPostGate.blocked(
                        ctx.accessToken(), ctx.externalId(), ctx.channelType(), ctx.channelStatus())) {
            return;
        }
        if (VkWallPostGate.cannotPost(ctx.accessToken(), ctx.externalId(), ctx.channelType())) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT,
                    VkWallPostGate.BLOCK_MESSAGE,
                    null,
                    null,
                    null,
                    null,
                    method,
                    null,
                    "vk_profile_unsupported",
                    ctx.tokenVersion());
        }
        throw new SocialApiException(
                ErrorClass.PERMISSION,
                "VK group access needs verification",
                null,
                null,
                null,
                null,
                method,
                null,
                "vk_channel_blocked",
                ctx.tokenVersion());
    }

    private void assertNoVkErrorForClips(JsonNode body) {
        if (body == null) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK empty response");
        }
        JsonNode error = body.get("error");
        if (error == null || error.isNull()) {
            return;
        }
        int code = error.path("error_code").asInt(0);
        String msg = error.path("error_msg").asText("VK error " + code);
        // 3 = unknown method; 15/203 = access denied — clips API not available for this app/token.
        if (code == 3
                || code == 15
                || code == 203
                || msg.toLowerCase(Locale.ROOT).contains("unknown method")) {
            VkFailureLog.warn(log, "shortVideo", code, msg);
            throw new SocialApiException(
                    ErrorClass.PERMANENT,
                    "vk_clips_unavailable: VK shortVideo/clips API is not available for this token or app ("
                            + msg
                            + ")",
                    422,
                    null,
                    null,
                    Integer.toString(code),
                    "shortVideo",
                    null,
                    "vk_clips_unavailable");
        }
        VkErrorPolicy.Decision decision = VkErrorPolicy.decide("shortVideo", code, null, msg, java.util.Set.of(), null);
        VkFailureLog.warn(log, "shortVideo", code, msg);
        throw new SocialApiException(
                decision.errorClass(),
                msg,
                null,
                retryAfterFor(code),
                null,
                Integer.toString(code),
                "shortVideo",
                null,
                decision.reasonCode());
    }

    private void assertNoVkErrorForBirthdays(JsonNode body) {
        if (body == null) {
            throw new SocialApiException(ErrorClass.RETRYABLE, "VK empty response");
        }
        JsonNode error = body.get("error");
        if (error == null || error.isNull()) {
            return;
        }
        int code = error.path("error_code").asInt(0);
        String msg = error.path("error_msg").asText("VK error " + code);
        if (code == 15 || code == 203 || code == 212 || code == 260 || code == 7) {
            VkFailureLog.warn(log, "groups.getMembers", code, msg);
            throw new SocialApiException(
                    ErrorClass.PERMANENT,
                    "vk_birthdays_forbidden: community token lacks rights to read members' birthdays via "
                            + "groups.getMembers (bdate). Grant members access or remove {birthdays}/{именинники}. "
                            + "("
                            + msg
                            + ")",
                    403,
                    null,
                    null,
                    Integer.toString(code),
                    "groups.getMembers",
                    null,
                    "vk_denied:groups.getMembers:" + code);
        }
        VkErrorPolicy.Decision decision =
                VkErrorPolicy.decide("groups.getMembers", code, null, msg, java.util.Set.of(), null);
        VkFailureLog.warn(log, "groups.getMembers", code, msg);
        throw new SocialApiException(
                decision.errorClass(),
                msg,
                null,
                retryAfterFor(code),
                null,
                Integer.toString(code),
                "groups.getMembers",
                null,
                decision.reasonCode());
    }

    /** Error 6 is per-second throttling. Error 9 pauses 15 min. Error 29 pauses 1 h, escalating later. */
    private static Duration retryAfterFor(int code) {
        Duration pause = ru.posts.ratelimit.VkRateLimitCooldown.pauseFor(code, 1, null);
        if (pause != null && !pause.isZero()) {
            return pause;
        }
        return switch (code) {
            case 6 -> Duration.ofSeconds(5);
            default -> null;
        };
    }

    private ErrorClass classifyVkErrorBody(String raw) {
        ParsedVkError parsed = parseVkError(raw);
        if (parsed == null) {
            return null;
        }
        return VkErrorPolicy.decide(
                        parsed.method(), parsed.code(), parsed.subcode(), parsed.message(), java.util.Set.of(), null)
                .errorClass();
    }

    private SocialApiException mapHttpError(RestClientResponseException ex) {
        return mapHttpError(ex, null, null);
    }

    /**
     * HTTP 200 is handled by {@link #assertNoVkError}. Here a VK JSON body is classified with method,
     * code and subcode. A 401/403 without that body is an auth failure, not a scope denial. The
     * provider exception is not attached: its message includes the raw body.
     */
    private SocialApiException mapHttpError(RestClientResponseException ex, String method, ChannelContext ctx) {
        int status = ex.getStatusCode().value();
        ParsedVkError parsed = parseVkError(responseBody(ex));
        if (parsed != null) {
            String resolvedMethod = parsed.method() != null ? parsed.method() : (method == null ? "vk" : method);
            Integer tokenVersion = ctx == null ? null : ctx.tokenVersion();
            java.util.Set<String> scopes = ctx == null ? java.util.Set.of() : ctx.grantedScopes();
            VkErrorPolicy.Decision decision = VkErrorPolicy.decide(
                    resolvedMethod, parsed.code(), parsed.subcode(), parsed.message(), scopes, tokenVersion);
            VkFailureLog.warn(log, resolvedMethod, parsed.code(), parsed.subcode(), parsed.message(), null);
            return new SocialApiException(
                    decision.errorClass(),
                    wallPostProfileTypeMessage(resolvedMethod, parsed.code(), ctx, parsed.message()),
                    status,
                    retryAfterFor(parsed.code()),
                    null,
                    Integer.toString(parsed.code()),
                    resolvedMethod,
                    parsed.subcode(),
                    decision.reasonCode(),
                    tokenVersion);
        }
        if (status == 429) {
            return new SocialApiException(
                    ErrorClass.RATE_LIMITED, "VK rate limited", status, Duration.ofSeconds(5), null);
        }
        if (status >= 500) {
            return new SocialApiException(ErrorClass.RETRYABLE, "VK 5xx: " + status, status, null, null);
        }
        if (status == 401 || status == 403) {
            return new SocialApiException(ErrorClass.AUTH, "VK auth failed", status, null, null);
        }
        if (status == 499) {
            return new SocialApiException(ErrorClass.UNKNOWN_OUTCOME, "VK response lost", status, null, null);
        }
        return new SocialApiException(ErrorClass.PERMANENT, "VK error: " + status, status, null, null);
    }

    private static String responseBody(RestClientResponseException ex) {
        try {
            return ex.getResponseBodyAsString();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private ParsedVkError parseVkError(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            JsonNode body = objectMapper.readTree(raw);
            JsonNode error = body.get("error");
            if (error == null || error.isNull() || !error.has("error_code")) {
                return null;
            }
            int code = error.path("error_code").asInt(0);
            String subcode = error.hasNonNull("error_subcode")
                    ? error.get("error_subcode").asText()
                    : null;
            String message = VkFailureLog.redact(error.path("error_msg").asText("VK error " + code));
            return new ParsedVkError(code, subcode, message, methodFromRequestParams(error));
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Method name from {@code request_params}. Token values are ignored. */
    private static String methodFromRequestParams(JsonNode error) {
        JsonNode params = error == null ? null : error.get("request_params");
        if (params == null || !params.isArray()) {
            return null;
        }
        for (JsonNode param : params) {
            if ("method".equalsIgnoreCase(param.path("key").asText(""))) {
                String value = param.path("value").asText("");
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    private record ParsedVkError(int code, String subcode, String message, String method) {}

    private static byte[] storyBytes(PostVariantContent content, boolean video) {
        List<MediaAssetRef> media = PostVariantMeta.media(content == null ? Map.of() : content.meta());
        if (!media.isEmpty() && media.getFirst().hasContentBytes()) {
            return media.getFirst().contentBytes();
        }
        throw new SocialApiException(
                ErrorClass.PERMANENT,
                "VK story publish requires media bytes from S3 (MediaPublishSupport); missing "
                        + (video ? "video" : "photo")
                        + " payload");
    }

    private static boolean addToNews(PostVariantContent content) {
        Map<String, Object> options = PostVariantMeta.options(content == null ? Map.of() : content.meta());
        Object raw = options.get("addToNews");
        if (raw == null) {
            return true;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return !"false".equals(s) && !"0".equals(s) && !"no".equals(s);
    }

    private static byte[] requireBytes(MediaAssetRef asset, long maxBytes, String kind) {
        if (!asset.hasContentBytes()) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT, "VK " + kind + " upload requires content bytes (load from S3 first)");
        }
        byte[] bytes = asset.contentBytes();
        if (maxBytes > 0 && bytes.length > maxBytes) {
            throw new SocialApiException(
                    ErrorClass.PERMANENT, "VK " + kind + " exceeds size limit of " + maxBytes + " bytes");
        }
        return bytes;
    }

    /** Same routing as uploadMedia. Already uploaded references never need this check. */
    public static String uploadScope(MediaAssetRef asset) {
        return switch (normalizeKind(asset.kind(), asset.mime())) {
            case "video", "clip" -> "video";
            case "doc" -> "docs";
            default -> "photos";
        };
    }

    private static String normalizeKind(String kind, String mime) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        if (k.contains("video") || k.contains("clip")) {
            return k.contains("clip") ? "clip" : "video";
        }
        if (k.contains("doc") || k.contains("file")) {
            return "doc";
        }
        if (k.contains("audio")) {
            return "doc";
        }
        if (mime != null) {
            String m = mime.toLowerCase(Locale.ROOT);
            if (m.startsWith("video/")) {
                return "video";
            }
            if (m.startsWith("image/")) {
                return "photo";
            }
        }
        return "photo";
    }

    private static String extensionForMime(String mime, String fallback) {
        if (mime == null) {
            return fallback;
        }
        return switch (mime.toLowerCase(Locale.ROOT)) {
            case "image/png" -> ".png";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            case "image/jpeg", "image/jpg" -> ".jpg";
            case "application/pdf" -> ".pdf";
            default -> fallback;
        };
    }

    private static String fingerprintOf(String idempotencyKey, PostVariantContent content) {
        String fromMeta = PostVariantMeta.fingerprint(content == null ? Map.of() : content.meta());
        if (fromMeta != null && !fromMeta.isBlank()) {
            return fromMeta;
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(idempotencyKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (Exception ex) {
            return idempotencyKey;
        }
    }

    /** Invisible marker appended by publisher for prod reconciliation when configured. */
    public static String fingerprintMarker(String fingerprint) {
        return "\u200b" + fingerprint + "\u200b";
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value == null) {
            return false;
        }
        String s = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return "true".equals(s) || "1".equals(s) || "yes".equals(s);
    }

    private static String token(ChannelContext ctx) {
        return ctx.accessToken() == null || ctx.accessToken().isBlank() ? "emulator-token" : ctx.accessToken();
    }

    private static String remoteUrl(String ownerId, String postId) {
        return "https://vk.com/wall" + ownerId + "_" + postId;
    }

    private static String storyUrl(String ownerId, String storyId) {
        return "https://vk.com/story" + ownerId + "_" + storyId;
    }

    private static String stripMinus(String ownerId) {
        if (ownerId == null) {
            return "0";
        }
        return ownerId.startsWith("-") ? ownerId.substring(1) : ownerId;
    }

    private static String trimTrailingSlash(String url, String fallback) {
        if (url == null || url.isBlank()) {
            return fallback;
        }
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }
}
