package ru.posts.emulator.vk;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.posts.emulator.config.EmulatorProperties;
import ru.posts.emulator.store.EmulatedPost;
import ru.posts.emulator.store.ModerationStore;
import ru.posts.emulator.store.Network;
import ru.posts.emulator.store.PostStore;
import ru.posts.emulator.web.PublishSupport;

@RestController
public class VkApiController {

    private final PostStore postStore;
    private final ModerationStore moderationStore;
    private final PublishSupport publishSupport;
    private final WallSourceStore wallSourceStore;
    private final StoryTokenStore storyTokenStore;
    private final VkUploadSessionStore uploadSessions;
    private final VkCallbackServerStore callbackServerStore;
    private final EmulatorProperties emulatorProperties;
    private final CommunityMessagesStore communityMessagesStore;
    private final AtomicLong photoSeq = new AtomicLong();

    public VkApiController(
            PostStore postStore,
            ModerationStore moderationStore,
            PublishSupport publishSupport,
            WallSourceStore wallSourceStore,
            StoryTokenStore storyTokenStore,
            VkUploadSessionStore uploadSessions,
            VkCallbackServerStore callbackServerStore,
            EmulatorProperties emulatorProperties,
            CommunityMessagesStore communityMessagesStore) {
        this.postStore = postStore;
        this.moderationStore = moderationStore;
        this.publishSupport = publishSupport;
        this.wallSourceStore = wallSourceStore;
        this.storyTokenStore = storyTokenStore;
        this.uploadSessions = uploadSessions;
        this.callbackServerStore = callbackServerStore;
        this.emulatorProperties = emulatorProperties;
        this.communityMessagesStore = communityMessagesStore;
    }

    @GetMapping({"/method/{method}", "/vk/method/{method}"})
    public ResponseEntity<?> methodGet(
            @PathVariable String method,
            @RequestParam MultiValueMap<String, String> params,
            HttpServletResponse rawResponse)
            throws IOException {
        return dispatch(method, params, rawResponse);
    }

    @PostMapping(
            path = {"/method/{method}", "/vk/method/{method}"},
            consumes = {
                MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                MediaType.MULTIPART_FORM_DATA_VALUE,
                MediaType.ALL_VALUE
            })
    public ResponseEntity<?> methodPost(
            @PathVariable String method,
            @RequestParam MultiValueMap<String, String> params,
            HttpServletResponse rawResponse)
            throws IOException {
        return dispatch(method, params, rawResponse);
    }

    /**
     * Stand-in for VK CDN (userapi.com / vkvideo) used by grabber media re-upload. {@code size}
     * controls the body length so tests can exercise the 50 MB video limit with a lowered threshold.
     */
    @GetMapping({"/vk/media/{name:.+}", "/media/{name:.+}"})
    public ResponseEntity<byte[]> media(
            @PathVariable String name, @RequestParam(name = "size", required = false) Integer size) {
        boolean video = name.endsWith(".mp4");
        int length = size == null ? (video ? 4096 : 512) : Math.max(4, Math.min(size, 64 * 1024 * 1024));
        byte[] body = new byte[length];
        byte[] header = video
                ? new byte[] {0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70}
                : new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        System.arraycopy(header, 0, body, 0, Math.min(header.length, length));
        return ResponseEntity.ok()
                .contentType(video ? MediaType.parseMediaType("video/mp4") : MediaType.IMAGE_JPEG)
                .body(body);
    }

    @PostMapping(
            path = {"/vk/upload/{uploadId}", "/upload/{uploadId}"},
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadPhoto(
            @PathVariable String uploadId,
            @RequestPart(name = "photo", required = false) MultipartFile photo,
            @RequestPart(name = "file", required = false) MultipartFile file,
            @RequestPart(name = "video_file", required = false) MultipartFile videoFile) {
        VkUploadSessionStore.Session session = uploadSessions.get(uploadId);
        if (session == null) {
            return Map.of("error", "unknown upload id");
        }
        MultipartFile payload = firstNonNull(videoFile, file, photo);
        session.uploaded = true;
        session.server = "emulated";
        session.photo = payload == null ? "emulated-photo" : payload.getOriginalFilename();
        session.hash = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        if (payload != null) {
            try {
                byte[] bytes = payload.getBytes();
                session.contentSize = bytes.length;
                session.contentSha256 = sha256Hex(bytes);
            } catch (IOException ex) {
                session.contentSha256 = null;
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("server", 1);
        body.put("photo", session.photo);
        body.put("hash", session.hash);
        body.put("file", "doc-file-" + uploadId);
        body.put("success", true);
        if (session.contentSha256 != null) {
            body.put("content_sha256", session.contentSha256);
            body.put("content_size", session.contentSize);
        }
        if (session.video) {
            body.put("video_id", photoSeq.incrementAndGet());
        }
        return body;
    }

    private ResponseEntity<?> dispatch(
            String method, MultiValueMap<String, String> params, HttpServletResponse rawResponse) throws IOException {
        String normalized = method == null ? "" : method.trim();
        return switch (normalized) {
            case "wall.post" -> wallPost(params, rawResponse);
            case "wall.repost" -> wallRepost(params, rawResponse);
            case "wall.delete" -> moderation(rawResponse, () -> wallDelete(params));
            case "wall.pin", "wall.unpin" -> ResponseEntity.ok(Map.of("response", 1));
            case "wall.createComment" -> moderation(rawResponse, () -> wallCreateComment(params));
            case "wall.closeComments" -> moderation(rawResponse, () -> wallCloseComments(params));
            case "wall.deleteComment" -> moderation(rawResponse, () -> deleteComment("wall", params));
            case "wall.restoreComment" -> moderation(rawResponse, () -> restoreComment("wall", params));
            case "photos.deleteComment" -> moderation(rawResponse, () -> deleteComment("photo", params));
            case "photos.restoreComment" -> moderation(rawResponse, () -> restoreComment("photo", params));
            case "video.deleteComment" -> moderation(rawResponse, () -> deleteComment("video", params));
            case "video.restoreComment" -> moderation(rawResponse, () -> restoreComment("video", params));
            case "market.deleteComment" -> moderation(rawResponse, () -> deleteComment("market", params));
            case "market.restoreComment" -> moderation(rawResponse, () -> restoreComment("market", params));
            case "board.deleteComment" -> moderation(rawResponse, () -> deleteComment("board", params));
            case "board.restoreComment" -> moderation(rawResponse, () -> restoreComment("board", params));
            case "groups.ban" -> moderation(rawResponse, () -> groupsBan(params));
            case "groups.unban" -> moderation(rawResponse, () -> groupsUnban(params));
            case "messages.send" -> moderation(rawResponse, () -> messagesSend(params));
            case "messages.isMessagesFromGroupAllowed" -> moderation(rawResponse, () -> messagesAllowed(params));
            case "execute" -> moderation(rawResponse, () -> executeBatch(params));
            case "photos.getWallUploadServer" -> ResponseEntity.ok(getWallUploadServer(params));
            case "photos.saveWallPhoto" -> ResponseEntity.ok(saveWallPhoto(params));
            case "video.save" -> ResponseEntity.ok(videoSave(params));
            case "video.get" -> ResponseEntity.ok(videoGet(params));
            case "docs.getWallUploadServer" -> ResponseEntity.ok(getDocUploadServer(params));
            case "docs.save" -> ResponseEntity.ok(docsSave(params));
            case "polls.create" -> ResponseEntity.ok(pollsCreate(params));
            case "stories.getPhotoUploadServer", "stories.getVideoUploadServer" -> storyUploadServer(
                    params, normalized.contains("Video"));
            case "stories.save" -> storiesSave(params, rawResponse);
            case "stories.delete" -> storiesDelete(params);
            case "wall.get" -> ResponseEntity.ok(wallGet(params));
            case "wall.getById" -> ResponseEntity.ok(wallGetById(params));
            case "wall.getComments" -> moderation(rawResponse, () -> ResponseEntity.ok(wallGetComments(params)));
            case "groups.getCallbackConfirmationCode" -> ResponseEntity.ok(callbackConfirmation(params));
            case "groups.getCallbackServers" -> ResponseEntity.ok(callbackServers(params));
            case "groups.addCallbackServer" -> ResponseEntity.ok(addCallbackServer(params));
            case "groups.setCallbackSettings" -> ResponseEntity.ok(setCallbackSettings(params));
            case "groups.deleteCallbackServer" -> ResponseEntity.ok(deleteCallbackServer(params));
            default -> ResponseEntity.ok(
                    Map.of("error", Map.of("error_code", 3, "error_msg", "Unknown method passed: " + normalized)));
        };
    }

    private ResponseEntity<?> moderation(
            HttpServletResponse rawResponse, java.util.function.Supplier<ResponseEntity<?>> success)
            throws IOException {
        return publishSupport.execute(Network.VK, rawResponse, success);
    }

    private Map<String, Object> callbackConfirmation(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        return Map.of(
                "response", Map.of("code", callbackServerStore.confirmationCode(groupId == null ? "0" : groupId)));
    }

    private Map<String, Object> callbackServers(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (VkCallbackServerStore.Server s : callbackServerStore.list(groupId == null ? "0" : groupId)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", Long.parseLong(s.id()));
            item.put("url", s.url());
            item.put("title", s.title());
            item.put("status", s.status());
            items.add(item);
        }
        return Map.of("response", Map.of("count", items.size(), "items", items));
    }

    private Map<String, Object> addCallbackServer(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        String url = first(params, "url");
        String title = first(params, "title");
        String secret = first(params, "secret_key");
        VkCallbackServerStore.Server existing = callbackServerStore.findByUrl(groupId == null ? "0" : groupId, url);
        if (existing != null) {
            return Map.of("response", Map.of("server_id", Long.parseLong(existing.id())));
        }
        List<VkCallbackServerStore.Server> current = callbackServerStore.list(groupId == null ? "0" : groupId);
        if (current.size() >= 10) {
            return Map.of("error", Map.of("error_code", 2000, "error_msg", "Servers number limit is reached"));
        }
        VkCallbackServerStore.Server created =
                callbackServerStore.add(groupId == null ? "0" : groupId, url, title == null ? "Posts" : title, secret);
        return Map.of("response", Map.of("server_id", Long.parseLong(created.id())));
    }

    private Map<String, Object> setCallbackSettings(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        String serverId = first(params, "server_id");
        Map<String, String> events = new LinkedHashMap<>();
        params.forEach((k, v) -> {
            if (k != null
                    && v != null
                    && !v.isEmpty()
                    && !"group_id".equals(k)
                    && !"server_id".equals(k)
                    && !"access_token".equals(k)
                    && !"v".equals(k)
                    && !"api_version".equals(k)) {
                events.put(k, v.get(0));
            }
        });
        callbackServerStore.setSettings(groupId == null ? "0" : groupId, serverId == null ? "0" : serverId, events);
        return Map.of("response", 1);
    }

    private Map<String, Object> deleteCallbackServer(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        String serverId = first(params, "server_id");
        callbackServerStore.delete(groupId == null ? "0" : groupId, serverId == null ? "" : serverId);
        return Map.of("response", 1);
    }

    private Map<String, Object> wallGet(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id", "domain");
        String filter = first(params, "filter");
        String countRaw = first(params, "count");
        int count = 20;
        if (countRaw != null) {
            try {
                count = Integer.parseInt(countRaw);
            } catch (NumberFormatException ignored) {
                count = 20;
            }
        }
        String owner = ownerId == null ? "0" : ownerId;
        if (filter != null && filter.equalsIgnoreCase("suggests")) {
            List<ModerationStore.SuggestedPost> suggests = moderationStore.listSuggests(owner);
            int limit = count <= 0 ? suggests.size() : Math.min(count, suggests.size());
            List<Map<String, Object>> items = suggests.stream()
                    .limit(limit)
                    .map(ModerationStore.SuggestedPost::toWallItem)
                    .toList();
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("count", suggests.size());
            response.put("items", items);
            return Map.of("response", response);
        }
        return wallSourceStore.wallGet(owner, count);
    }

    private Map<String, Object> wallGetComments(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id");
        String countRaw = first(params, "count");
        int count = 100;
        if (countRaw != null) {
            try {
                count = Integer.parseInt(countRaw);
            } catch (NumberFormatException ignored) {
                count = 100;
            }
        }
        String owner = ownerId == null ? "0" : ownerId;
        List<ModerationStore.EmulatedComment> comments = moderationStore.listComments(Network.VK, owner);
        int limit = count <= 0 ? comments.size() : Math.min(count, comments.size());
        List<Map<String, Object>> items = new ArrayList<>();
        for (ModerationStore.EmulatedComment comment : comments) {
            if (comment.deleted()) {
                continue;
            }
            if (items.size() >= limit) {
                break;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", Long.parseLong(comment.commentId()));
            item.put("from_id", 1L);
            item.put("post_id", 1L);
            item.put("text", comment.text() == null ? "" : comment.text());
            item.put("date", comment.createdAt().getEpochSecond());
            items.add(item);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("count", items.size());
        response.put("items", items);
        return Map.of("response", response);
    }

    private Map<String, Object> wallGetById(MultiValueMap<String, String> params) {
        String postsParam = first(params, "posts", "post_ids");
        List<Map<String, Object>> items = new ArrayList<>();
        if (postsParam != null && !postsParam.isBlank()) {
            for (String token : postsParam.split(",")) {
                String trimmed = token.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String ownerId;
                String postId;
                int underscore = trimmed.lastIndexOf('_');
                if (underscore > 0) {
                    ownerId = trimmed.substring(0, underscore);
                    postId = trimmed.substring(underscore + 1);
                } else {
                    ownerId = first(params, "owner_id");
                    postId = trimmed;
                }
                Optional<EmulatedPost> found = postStore.findByRemoteId(Network.VK, ownerId, postId);
                if (found.isPresent()) {
                    EmulatedPost post = found.get();
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", Long.parseLong(post.remotePostId()));
                    item.put(
                            "owner_id",
                            post.channelId() == null
                                    ? 0L
                                    : Long.parseLong(post.channelId().replace("+", "")));
                    item.put("text", post.text() == null ? "" : post.text());
                    item.put("date", post.createdAt().getEpochSecond());
                    items.add(item);
                } else {
                    // Also check wall source fixtures.
                    Map<String, Object> wall = wallSourceStore.wallGet(ownerId == null ? "0" : ownerId, 100);
                    @SuppressWarnings("unchecked")
                    Map<String, Object> response = (Map<String, Object>) wall.get("response");
                    if (response != null && response.get("items") instanceof List<?> list) {
                        for (Object raw : list) {
                            if (raw instanceof Map<?, ?> m
                                    && String.valueOf(m.get("id")).equals(postId)) {
                                Map<String, Object> item = new LinkedHashMap<>();
                                m.forEach((k, v) -> item.put(String.valueOf(k), v));
                                items.add(item);
                            }
                        }
                    }
                }
            }
        }
        return Map.of("response", Map.of("items", items));
    }

    private ResponseEntity<?> wallPost(MultiValueMap<String, String> params, HttpServletResponse rawResponse)
            throws IOException {
        return publishSupport.execute(Network.VK, rawResponse, () -> {
            String ownerId = first(params, "owner_id", "from_group");
            String message = first(params, "message", "text");
            String guid = first(params, "guid");
            String attachments = first(params, "attachments");
            String postIdParam = first(params, "post_id");

            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("attachments", attachments);
            metadata.put("from_group", first(params, "from_group"));
            metadata.put("signed", first(params, "signed"));
            metadata.put("mute_notifications", first(params, "mute_notifications"));
            metadata.put("close_comments", first(params, "close_comments"));
            metadata.put("action_button", first(params, "action_button"));
            metadata.put("copyright", first(params, "copyright"));
            metadata.put("lat", first(params, "lat"));
            metadata.put("long", first(params, "long"));
            metadata.put("donut_paid_duration", first(params, "donut_paid_duration"));
            metadata.put("primary_attachments_mode", first(params, "primary_attachments_mode"));
            metadata.put("publish_date", first(params, "publish_date"));
            metadata.put("guid", guid);
            metadata.put("access_token_present", first(params, "access_token") != null);

            String owner = ownerId == null ? "0" : ownerId;

            // BE-33: wall.post with post_id publishes a suggested post.
            if (postIdParam != null && !postIdParam.isBlank()) {
                long suggestId = Long.parseLong(postIdParam);
                Optional<ModerationStore.SuggestedPost> suggest = moderationStore.removeSuggest(owner, suggestId);
                metadata.put("published_suggest_id", suggestId);
                metadata.put("contentType", "suggest_published");
                String text = message;
                if ((text == null || text.isBlank()) && suggest.isPresent()) {
                    Object suggestText = suggest.get().fields().get("text");
                    text = suggestText == null ? "" : String.valueOf(suggestText);
                }
                // Keep the same post id as the suggest when publishing.
                EmulatedPost post = postStore.seed(Network.VK, owner, postIdParam, text, null, metadata);
                Map<String, Object> wallItem = new LinkedHashMap<>();
                wallItem.put("id", Long.parseLong(post.remotePostId()));
                wallItem.put("text", text == null ? "" : text);
                wallItem.put("date", System.currentTimeMillis() / 1000L);
                wallItem.put("post_type", "post");
                wallSourceStore.add(owner, wallItem);

                Map<String, Object> response = new LinkedHashMap<>();
                response.put("post_id", Long.parseLong(post.remotePostId()));
                return ResponseEntity.ok(Map.of("response", response));
            }

            ResponseEntity<?> publishDateError = rejectPublishDate(params);
            if (publishDateError != null) {
                return publishDateError;
            }

            PostStore.CreateResult result = postStore.createOrGet(Network.VK, owner, guid, message, metadata);

            // Mirror into wall.get fixtures so API-mode findExisting works against the emulator.
            Map<String, Object> wallItem = new LinkedHashMap<>();
            wallItem.put("id", Long.parseLong(result.post().remotePostId()));
            wallItem.put("text", message == null ? "" : message);
            String publishDate = first(params, "publish_date");
            long date = System.currentTimeMillis() / 1000L;
            if (publishDate != null && !publishDate.isBlank()) {
                date = Long.parseLong(publishDate);
                wallItem.put("postponed", 1);
            }
            wallItem.put("date", date);
            wallSourceStore.add(owner, wallItem);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("post_id", Long.parseLong(result.post().remotePostId()));
            if (!result.created()) {
                response.put("post_already_exists", 1);
            }
            return ResponseEntity.ok(Map.of("response", response));
        });
    }

    private ResponseEntity<?> wallRepost(MultiValueMap<String, String> params, HttpServletResponse rawResponse)
            throws IOException {
        return publishSupport.execute(Network.VK, rawResponse, () -> wallRepostNested(params));
    }

    private ResponseEntity<?> wallRepostNested(MultiValueMap<String, String> params) {
        String object = first(params, "object");
        String groupId = first(params, "group_id");
        if (object == null || !object.startsWith("wall") || groupId == null || groupId.isBlank()) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of(
                            "error_code",
                            100,
                            "error_msg",
                            "object and group_id are required",
                            "request_params",
                            List.of())));
        }
        ResponseEntity<?> publishDateError = rejectPublishDate(params);
        if (publishDateError != null) {
            return publishDateError;
        }
        String owner = groupId.startsWith("-") ? groupId : "-" + groupId;
        String message = first(params, "message");
        String guid = first(params, "guid");
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("object", object);
        metadata.put("repost", 1);
        metadata.put("publish_date", first(params, "publish_date"));
        metadata.put("guid", guid);
        metadata.put("group_id", groupId);
        PostStore.CreateResult result =
                postStore.createOrGet(Network.VK, owner, guid == null ? object + ":" + owner : guid, message, metadata);
        Map<String, Object> wallItem = new LinkedHashMap<>();
        wallItem.put("id", Long.parseLong(result.post().remotePostId()));
        wallItem.put("text", message == null ? "" : message);
        wallItem.put("copy_history", List.of(Map.of("object", object)));
        String publishDate = first(params, "publish_date");
        long date = System.currentTimeMillis() / 1000L;
        if (publishDate != null && !publishDate.isBlank()) {
            date = Long.parseLong(publishDate);
            wallItem.put("postponed", 1);
        }
        wallItem.put("date", date);
        wallSourceStore.add(owner, wallItem);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", 1);
        response.put("post_id", Long.parseLong(result.post().remotePostId()));
        response.put("reposts_count", 1);
        response.put("likes_count", 0);
        if (!result.created()) {
            response.put("post_already_exists", 1);
        }
        return ResponseEntity.ok(Map.of("response", response));
    }

    /** VK postponed posts: publish_date must be in the future and at most 7 days ahead. */
    private ResponseEntity<?> rejectPublishDate(MultiValueMap<String, String> params) {
        String raw = first(params, "publish_date");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        long epoch;
        try {
            epoch = Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of("error_code", 100, "error_msg", "publish_date is invalid", "request_params", List.of())));
        }
        long now = System.currentTimeMillis() / 1000L;
        long max = now + 7L * 24 * 3600;
        if (epoch <= now || epoch > max) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of(
                            "error_code",
                            100,
                            "error_msg",
                            "publish_date must be within 7 days",
                            "request_params",
                            List.of())));
        }
        return null;
    }

    private ResponseEntity<?> wallDelete(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id");
        String postId = first(params, "post_id");
        postStore.deleteByRemoteId(Network.VK, ownerId, postId);
        if (postId != null) {
            try {
                moderationStore.removeSuggest(ownerId == null ? "0" : ownerId, Long.parseLong(postId));
            } catch (NumberFormatException ignored) {
                // ignore
            }
        }
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> wallCloseComments(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id");
        String postId = first(params, "post_id");
        boolean updated = postStore.mergeMetadata(
                Network.VK, ownerId, postId, Map.of("close_comments", "1", "comments_closed", true));
        if (!updated) {
            return ResponseEntity.ok(Map.of(
                    "error", Map.of("error_code", 100, "error_msg", "post not found", "request_params", List.of())));
        }
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> wallCreateComment(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id");
        String text = first(params, "message", "text");
        String replyTo = first(params, "reply_to_comment");
        ModerationStore.EmulatedComment comment =
                moderationStore.putComment(Network.VK, ownerId, null, "wall", text, null, false);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("post_id", first(params, "post_id"));
        meta.put("from_group", first(params, "from_group"));
        meta.put("attachments", first(params, "attachments"));
        meta.put("guid", first(params, "guid"));
        moderationStore.putCommentMeta(comment.commentId(), meta);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("comment_id", Long.parseLong(comment.commentId()));
        response.put("parents_stack", List.of());
        if (replyTo != null) {
            response.put("reply_to_comment", replyTo);
        }
        return ResponseEntity.ok(Map.of("response", response));
    }

    private ResponseEntity<?> deleteComment(String type, MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id", "group_id");
        String commentId = first(params, "comment_id");
        if (commentId == null) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of("error_code", 100, "error_msg", "comment_id is required", "request_params", List.of())));
        }
        moderationStore.deleteComment(Network.VK, ownerId, commentId, type);
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> restoreComment(String type, MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id", "group_id");
        String commentId = first(params, "comment_id");
        if (commentId == null) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of("error_code", 100, "error_msg", "comment_id is required", "request_params", List.of())));
        }
        Optional<ModerationStore.EmulatedComment> restored =
                moderationStore.restoreComment(Network.VK, ownerId, commentId);
        if (restored.isEmpty()) {
            // Create as restored for idempotent restore of unknown comments.
            moderationStore.putComment(Network.VK, ownerId, commentId, type, "", null, false);
        }
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> groupsBan(MultiValueMap<String, String> params) {
        // VK: group_id = community, owner_id = user being banned.
        String groupId = first(params, "group_id");
        String userId = first(params, "owner_id", "user_id");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("end_date", first(params, "end_date"));
        payload.put("reason", first(params, "reason"));
        payload.put("comment", first(params, "comment"));
        payload.put("comment_visible", first(params, "comment_visible"));
        moderationStore.ban(Network.VK, groupId, userId, payload);
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> groupsUnban(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id");
        String userId = first(params, "owner_id", "user_id");
        moderationStore.unban(Network.VK, groupId, userId);
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> messagesSend(MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = communityMessagesStore.findByToken(first(params, "access_token"));
        if (community != null) {
            long peerId = 0;
            try {
                String rawPeer = first(params, "peer_id", "user_id");
                peerId = rawPeer == null ? 0 : Long.parseLong(rawPeer);
            } catch (NumberFormatException ignored) {
                peerId = 0;
            }
            long messageId = communityMessagesStore.send(community, peerId, first(params, "message"));
            return ResponseEntity.ok(Map.of("response", messageId));
        }
        long messageId = photoSeq.incrementAndGet();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message_id", messageId);
        String peerId = first(params, "peer_id", "user_id");
        if (peerId != null) {
            response.put("peer_id", peerId);
        }
        return ResponseEntity.ok(Map.of("response", messageId));
    }

    private ResponseEntity<?> messagesAllowed(MultiValueMap<String, String> params) {
        // Emulator defaults to allowed unless scenario forced an error earlier.
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> executeBatch(MultiValueMap<String, String> params) {
        String code = first(params, "code");
        if (code == null || code.isBlank()) {
            return ResponseEntity.ok(Map.of(
                    "error", Map.of("error_code", 100, "error_msg", "code is required", "request_params", List.of())));
        }
        // Linear scan — no regex — to avoid ReDoS on attacker-controlled execute code.
        List<ExecuteCall> calls = parseExecuteCalls(code, 25);
        List<Object> results = new ArrayList<>(calls.size());
        for (ExecuteCall call : calls) {
            MultiValueMap<String, String> callParams = parseExecuteArgs(call.argsJson());
            // Carry over access_token from outer execute call.
            if (first(params, "access_token") != null && callParams.getFirst("access_token") == null) {
                callParams.add("access_token", first(params, "access_token"));
            }
            ResponseEntity<?> result = dispatchSync(call.method(), callParams);
            Object body = result.getBody();
            if (body instanceof Map<?, ?> map && map.containsKey("response")) {
                results.add(map.get("response"));
            } else if (body instanceof Map<?, ?> map && map.containsKey("error")) {
                results.add(map);
            } else {
                results.add(body);
            }
        }
        return ResponseEntity.ok(Map.of("response", results));
    }

    /**
     * Parses {@code API.method({...})} / {@code API.method()} calls with O(n) scanning only.
     * Nested braces inside string literals are not supported (emulator execute codes are flat).
     */
    static List<ExecuteCall> parseExecuteCalls(String code, int maxCalls) {
        List<ExecuteCall> calls = new ArrayList<>();
        if (code == null || code.isEmpty() || maxCalls <= 0) {
            return calls;
        }
        int i = 0;
        int n = code.length();
        while (i < n && calls.size() < maxCalls) {
            int apiAt = code.indexOf("API.", i);
            if (apiAt < 0) {
                break;
            }
            int methodStart = apiAt + 4;
            int methodEnd = methodStart;
            while (methodEnd < n) {
                char c = code.charAt(methodEnd);
                if ((c >= 'a' && c <= 'z')
                        || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9')
                        || c == '_'
                        || c == '.') {
                    methodEnd++;
                } else {
                    break;
                }
            }
            if (methodEnd == methodStart) {
                i = methodStart;
                continue;
            }
            int cursor = methodEnd;
            while (cursor < n && Character.isWhitespace(code.charAt(cursor))) {
                cursor++;
            }
            if (cursor >= n || code.charAt(cursor) != '(') {
                i = methodEnd;
                continue;
            }
            cursor++; // skip '('
            while (cursor < n && Character.isWhitespace(code.charAt(cursor))) {
                cursor++;
            }
            String argsJson = "";
            if (cursor < n && code.charAt(cursor) == '{') {
                int depth = 0;
                int argsStart = cursor;
                while (cursor < n) {
                    char c = code.charAt(cursor);
                    if (c == '{') {
                        depth++;
                    } else if (c == '}') {
                        depth--;
                        if (depth == 0) {
                            cursor++;
                            argsJson = code.substring(argsStart, cursor);
                            break;
                        }
                    }
                    cursor++;
                }
                if (depth != 0) {
                    // Unbalanced braces — stop parsing further calls.
                    break;
                }
            }
            while (cursor < n && Character.isWhitespace(code.charAt(cursor))) {
                cursor++;
            }
            if (cursor >= n || code.charAt(cursor) != ')') {
                i = methodEnd;
                continue;
            }
            cursor++; // skip ')'
            calls.add(new ExecuteCall(code.substring(methodStart, methodEnd), argsJson));
            i = cursor;
        }
        return calls;
    }

    record ExecuteCall(String method, String argsJson) {}

    /** Execute nested API calls without re-entering scenario faults / HTTP layer. */
    private ResponseEntity<?> dispatchSync(String method, MultiValueMap<String, String> params) {
        String normalized = method == null ? "" : method.trim();
        return switch (normalized) {
            case "wall.delete" -> wallDelete(params);
            case "wall.createComment" -> wallCreateComment(params);
            case "wall.closeComments" -> wallCloseComments(params);
            case "wall.deleteComment" -> deleteComment("wall", params);
            case "wall.restoreComment" -> restoreComment("wall", params);
            case "photos.deleteComment" -> deleteComment("photo", params);
            case "photos.restoreComment" -> restoreComment("photo", params);
            case "video.deleteComment" -> deleteComment("video", params);
            case "video.restoreComment" -> restoreComment("video", params);
            case "market.deleteComment" -> deleteComment("market", params);
            case "market.restoreComment" -> restoreComment("market", params);
            case "board.deleteComment" -> deleteComment("board", params);
            case "board.restoreComment" -> restoreComment("board", params);
            case "groups.ban" -> groupsBan(params);
            case "groups.unban" -> groupsUnban(params);
            case "messages.send" -> messagesSend(params);
            case "messages.isMessagesFromGroupAllowed" -> messagesAllowed(params);
            case "wall.get" -> ResponseEntity.ok(wallGet(params));
            case "wall.getById" -> ResponseEntity.ok(wallGetById(params));
            case "wall.repost" -> wallRepostNested(params);
            case "wall.post" -> {
                // Nested wall.post without publishSupport (fault already applied on execute).
                try {
                    yield wallPostNested(params);
                } catch (Exception ex) {
                    yield ResponseEntity.ok(Map.of(
                            "error",
                            Map.of("error_code", 10, "error_msg", ex.getMessage(), "request_params", List.of())));
                }
            }
            default -> ResponseEntity.ok(
                    Map.of("error", Map.of("error_code", 3, "error_msg", "Unknown method passed: " + normalized)));
        };
    }

    private ResponseEntity<?> wallPostNested(MultiValueMap<String, String> params) {
        String ownerId = first(params, "owner_id", "from_group");
        String message = first(params, "message", "text");
        String guid = first(params, "guid");
        String postIdParam = first(params, "post_id");
        String owner = ownerId == null ? "0" : ownerId;
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("guid", guid);
        metadata.put("from_group", first(params, "from_group"));
        metadata.put("signed", first(params, "signed"));
        if (postIdParam != null && !postIdParam.isBlank()) {
            long suggestId = Long.parseLong(postIdParam);
            Optional<ModerationStore.SuggestedPost> suggest = moderationStore.removeSuggest(owner, suggestId);
            String text = message;
            if ((text == null || text.isBlank()) && suggest.isPresent()) {
                Object suggestText = suggest.get().fields().get("text");
                text = suggestText == null ? "" : String.valueOf(suggestText);
            }
            EmulatedPost post = postStore.seed(Network.VK, owner, postIdParam, text, null, metadata);
            wallSourceStore.add(
                    owner, Map.of("id", Long.parseLong(post.remotePostId()), "text", text == null ? "" : text));
            return ResponseEntity.ok(Map.of("response", Map.of("post_id", Long.parseLong(post.remotePostId()))));
        }
        PostStore.CreateResult result = postStore.createOrGet(Network.VK, owner, guid, message, metadata);
        return ResponseEntity.ok(Map.of(
                "response", Map.of("post_id", Long.parseLong(result.post().remotePostId()))));
    }

    private static MultiValueMap<String, String> parseExecuteArgs(String argsJson) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        if (argsJson == null || argsJson.isBlank() || "{}".equals(argsJson.trim())) {
            return params;
        }
        // Simple key:value parser for API.method({owner_id: -1, comment_id: 5}) / JSON-ish.
        String body = argsJson.trim();
        if (body.startsWith("{") && body.endsWith("}")) {
            body = body.substring(1, body.length() - 1);
        }
        if (body.isBlank()) {
            return params;
        }
        for (String part : body.split(",")) {
            String[] kv = part.split(":", 2);
            if (kv.length != 2) {
                continue;
            }
            String key = kv[0].trim().replace("\"", "").replace("'", "");
            String value = kv[1].trim().replace("\"", "").replace("'", "");
            if (!key.isEmpty()) {
                params.add(key, value);
            }
        }
        return params;
    }

    private Map<String, Object> getWallUploadServer(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id", "owner_id");
        VkUploadSessionStore.Session session = uploadSessions.create(groupId);
        String uploadUrl = emulatorProperties.absolute("/vk/upload/" + session.uploadId());
        return Map.of("response", Map.of("upload_url", uploadUrl, "album_id", -1, "user_id", 1));
    }

    private Map<String, Object> saveWallPhoto(MultiValueMap<String, String> params) {
        long id = photoSeq.incrementAndGet();
        String ownerId = first(params, "group_id", "user_id", "owner_id");
        long owner = ownerId == null ? 1L : Long.parseLong(ownerId.replace("-", ""));
        Map<String, Object> photo = new LinkedHashMap<>();
        photo.put("id", id);
        photo.put("album_id", -7);
        photo.put("owner_id", -owner);
        photo.put("text", "");
        photo.put("access_key", UUID.randomUUID().toString().substring(0, 8));
        return Map.of("response", java.util.List.of(photo));
    }

    private Map<String, Object> videoSave(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id", "owner_id");
        VkUploadSessionStore.Session session = uploadSessions.create(groupId);
        session.video = true;
        long videoId = photoSeq.incrementAndGet();
        long owner = groupId == null ? 1L : Long.parseLong(groupId.replace("-", ""));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("upload_url", emulatorProperties.absolute("/vk/upload/" + session.uploadId()));
        response.put("video_id", videoId);
        response.put("owner_id", -owner);
        return Map.of("response", response);
    }

    /**
     * Grabber video re-upload: resolves {@code videos=owner_id_video_id[_access_key]} against
     * attachments seeded on emulated walls. Public videos without explicit {@code files} get an
     * mp4 served by {@code /vk/media/}; private / external ones are returned as seeded.
     */
    private Map<String, Object> videoGet(MultiValueMap<String, String> params) {
        String videos = first(params, "videos");
        List<Map<String, Object>> items = new ArrayList<>();
        if (videos != null) {
            for (String key : videos.split(",")) {
                String[] parts = key.trim().split("_");
                if (parts.length < 2) {
                    continue;
                }
                String owner = parts[0];
                String id = parts[1];
                wallSourceStore.findAttachment("video", owner, id).ifPresent(video -> {
                    boolean isPrivate = "1".equals(String.valueOf(video.get("is_private")));
                    if (!video.containsKey("files") && !isPrivate && !video.containsKey("platform")) {
                        video.put(
                                "files",
                                Map.of(
                                        "mp4_480",
                                        emulatorProperties.absolute("/vk/media/video" + owner + "_" + id + ".mp4")));
                    }
                    items.add(video);
                });
            }
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("count", items.size());
        response.put("items", items);
        return Map.of("response", response);
    }

    private Map<String, Object> getDocUploadServer(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id", "owner_id");
        VkUploadSessionStore.Session session = uploadSessions.create(groupId);
        return Map.of(
                "response", Map.of("upload_url", emulatorProperties.absolute("/vk/upload/" + session.uploadId())));
    }

    private Map<String, Object> docsSave(MultiValueMap<String, String> params) {
        long id = photoSeq.incrementAndGet();
        String ownerId = first(params, "group_id", "owner_id");
        long owner = ownerId == null ? 1L : Long.parseLong(ownerId.replace("-", ""));
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("id", id);
        doc.put("owner_id", -owner);
        doc.put("title", first(params, "title"));
        return Map.of("response", Map.of("type", "doc", "doc", doc));
    }

    private Map<String, Object> pollsCreate(MultiValueMap<String, String> params) {
        long id = photoSeq.incrementAndGet();
        String ownerId = first(params, "owner_id", "group_id");
        long owner = ownerId == null ? -1L : Long.parseLong(ownerId);
        Map<String, Object> poll = new LinkedHashMap<>();
        poll.put("id", id);
        poll.put("owner_id", owner);
        poll.put("question", first(params, "question"));
        return Map.of("response", poll);
    }

    private ResponseEntity<?> storyUploadServer(MultiValueMap<String, String> params, boolean video) {
        ResponseEntity<?> revoked = storyAuthGuard(params);
        if (revoked != null) {
            return revoked;
        }
        return ResponseEntity.ok(getStoryUploadServer(params, video));
    }

    private Map<String, Object> getStoryUploadServer(MultiValueMap<String, String> params, boolean video) {
        String groupId = first(params, "group_id", "owner_id");
        VkUploadSessionStore.Session session = uploadSessions.create(groupId);
        session.linkText = first(params, "link_text");
        session.linkUrl = first(params, "link_url");
        session.guid = first(params, "guid");
        session.video = video;
        String uploadUrl = emulatorProperties.absolute("/vk/upload/" + session.uploadId());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("upload_url", uploadUrl);
        response.put("user_id", 1);
        return Map.of("response", response);
    }

    private ResponseEntity<?> storiesSave(MultiValueMap<String, String> params, HttpServletResponse rawResponse)
            throws IOException {
        ResponseEntity<?> revoked = storyAuthGuard(params);
        if (revoked != null) {
            return revoked;
        }
        return publishSupport.execute(Network.VK, rawResponse, () -> {
            String guid = first(params, "guid");
            // Resolve upload session by guid only — never scan all sessions (leaks group_id across ITs).
            VkUploadSessionStore.Session session = uploadSessions.findByGuid(guid);

            String ownerId = first(params, "owner_id", "group_id");
            if (ownerId == null && session != null && session.groupId != null) {
                ownerId = session.groupId;
            }
            if (ownerId == null) {
                ownerId = "0";
            }
            // Normalize to digits (channel external_id in publisher ITs is without leading '-').
            String channelId = ownerId.startsWith("-") ? ownerId.substring(1) : ownerId;

            boolean video = session != null && session.video;
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("contentType", "story");
            String linkText = first(params, "link_text");
            String linkUrl = first(params, "link_url");
            if (linkText == null && session != null) {
                linkText = session.linkText;
            }
            if (linkUrl == null && session != null) {
                linkUrl = session.linkUrl;
            }
            metadata.put("link_text", linkText);
            metadata.put("link_url", linkUrl);
            metadata.put("mediaKind", video ? "video" : "photo");
            if (session != null && session.contentSha256 != null) {
                metadata.put("contentSha256", session.contentSha256);
                metadata.put("contentSize", session.contentSize);
            }

            PostStore.CreateResult result = postStore.createOrGet(Network.VK, channelId, guid, "story", metadata);
            long storyId;
            try {
                storyId = Long.parseLong(result.post().remotePostId());
            } catch (NumberFormatException ex) {
                storyId = photoSeq.incrementAndGet();
            }
            long ownerNumeric = Long.parseLong(channelId.replace("-", ""));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", storyId);
            item.put("owner_id", -ownerNumeric);
            item.put("type", video ? "video" : "photo");
            return ResponseEntity.ok(Map.of("response", Map.of("items", java.util.List.of(item))));
        });
    }

    private ResponseEntity<?> storiesDelete(MultiValueMap<String, String> params) {
        ResponseEntity<?> revoked = storyAuthGuard(params);
        if (revoked != null) {
            return revoked;
        }
        return ResponseEntity.ok(Map.of("response", 1));
    }

    private ResponseEntity<?> storyAuthGuard(MultiValueMap<String, String> params) {
        String groupId = first(params, "group_id", "owner_id");
        if (groupId != null && storyTokenStore.isRevoked(groupId)) {
            return ResponseEntity.ok(Map.of(
                    "error",
                    Map.of(
                            "error_code",
                            5,
                            "error_msg",
                            "User authorization failed: story token revoked",
                            "request_params",
                            java.util.List.of())));
        }
        return null;
    }

    private static MultipartFile firstNonNull(MultipartFile... files) {
        if (files == null) {
            return null;
        }
        for (MultipartFile file : files) {
            if (file != null && !file.isEmpty()) {
                return file;
            }
        }
        for (MultipartFile file : files) {
            if (file != null) {
                return file;
            }
        }
        return null;
    }

    private static String first(MultiValueMap<String, String> params, String... names) {
        for (String name : names) {
            String value = params.getFirst(name);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (Exception ex) {
            // SHA-256 is always available on the JDK; keep a deterministic non-truncating fallback.
            return "sha256-unavailable-" + bytes.length;
        }
    }
}
