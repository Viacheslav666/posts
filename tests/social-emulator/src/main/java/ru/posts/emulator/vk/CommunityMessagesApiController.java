package ru.posts.emulator.vk;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.emulator.connect.EmulatorConnectProperties;

@RestController
public class CommunityMessagesApiController {

    private final CommunityMessagesStore store;
    private final EmulatorConnectProperties connectProperties;

    public CommunityMessagesApiController(CommunityMessagesStore store, EmulatorConnectProperties connectProperties) {
        this.store = store;
        this.connectProperties = connectProperties;
    }

    @GetMapping({"/method/groups.getTokenPermissions", "/vk/method/groups.getTokenPermissions"})
    public Map<String, Object> tokenPermissionsGet(@RequestParam MultiValueMap<String, String> params) {
        return tokenPermissions(params);
    }

    @PostMapping(
            path = {"/method/groups.getTokenPermissions", "/vk/method/groups.getTokenPermissions"},
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> tokenPermissionsPost(@RequestParam MultiValueMap<String, String> params) {
        return tokenPermissions(params);
    }

    @PostMapping(
            path = {"/method/groups.getById", "/vk/method/groups.getById"},
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> groupsGetByIdPost(@RequestParam MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = store.findByToken(first(params, "access_token"));
        if (community == null) {
            return Map.of("error", Map.of("error_code", 5, "error_msg", "User authorization failed"));
        }
        return Map.of("response", List.of(community.groupPayload()));
    }

    @GetMapping({"/method/messages.getConversations", "/vk/method/messages.getConversations"})
    public Map<String, Object> conversationsGet(@RequestParam MultiValueMap<String, String> params) {
        return conversations(params);
    }

    @PostMapping(
            path = {"/method/messages.getConversations", "/vk/method/messages.getConversations"},
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> conversationsPost(@RequestParam MultiValueMap<String, String> params) {
        return conversations(params);
    }

    @GetMapping({"/method/messages.getHistory", "/vk/method/messages.getHistory"})
    public Map<String, Object> historyGet(@RequestParam MultiValueMap<String, String> params) {
        return history(params);
    }

    @PostMapping(
            path = {"/method/messages.getHistory", "/vk/method/messages.getHistory"},
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> historyPost(@RequestParam MultiValueMap<String, String> params) {
        return history(params);
    }

    @GetMapping({"/method/messages.markAsRead", "/vk/method/messages.markAsRead"})
    public Map<String, Object> markReadGet(@RequestParam MultiValueMap<String, String> params) {
        return markRead(params);
    }

    @PostMapping(
            path = {"/method/messages.markAsRead", "/vk/method/messages.markAsRead"},
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> markReadPost(@RequestParam MultiValueMap<String, String> params) {
        return markRead(params);
    }

    @GetMapping("/oauth/vk/community/authorize")
    public ResponseEntity<?> communityAuthorize(
            HttpServletRequest request, @RequestParam MultiValueMap<String, String> params) {
        String redirectUri = first(params, "redirect_uri");
        if (redirectUri == null || redirectUri.isBlank() || !isAllowedMessagesRedirect(redirectUri)) {
            return ResponseEntity.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("error", "redirect_uri_not_allowed"));
        }
        List<Long> groupIds = parseGroupIds(first(params, "group_ids"));
        if (groupIds.isEmpty()) {
            groupIds = List.of(CommunityMessagesStore.DEFAULT_GROUP_ID);
        }
        StringBuilder fragment = new StringBuilder();
        for (int i = 0; i < groupIds.size(); i++) {
            long groupId = groupIds.get(i);
            CommunityMessagesStore.Community community = store.ensureCommunity(groupId);
            if (i > 0) {
                fragment.append('&');
            }
            fragment.append("access_token_")
                    .append(groupId)
                    .append('=')
                    .append(URLEncoder.encode(community.token(), StandardCharsets.UTF_8))
                    .append("&expires_in_")
                    .append(groupId)
                    .append("=0");
        }
        // Real VK community Implicit Flow returns access_token_<groupId> and may omit state.
        String location = redirectUri + "#" + fragment;
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(location))
                .build();
    }

    private static List<Long> parseGroupIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            try {
                long groupId = Long.parseLong(part.trim());
                if (groupId > 0 && !ids.contains(groupId)) {
                    ids.add(groupId);
                }
            } catch (NumberFormatException ignored) {
                // Skip malformed group ids from the authorize query.
            }
        }
        return ids;
    }

    private Map<String, Object> tokenPermissions(MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = store.findByToken(first(params, "access_token"));
        if (community == null) {
            return Map.of("error", Map.of("error_code", 27, "error_msg", "Group authorization failed"));
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("mask", 4096);
        response.put("permissions", List.of(Map.of("name", "messages", "setting", 4096)));
        return Map.of("response", response);
    }

    private Map<String, Object> conversations(MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = requireCommunity(params);
        if (community == null) {
            return authError();
        }
        String filter = first(params, "filter");
        int offset = parseInt(first(params, "offset"), 0);
        int count = parseInt(first(params, "count"), 20);
        return Map.of("response", store.conversations(community, filter, offset, count));
    }

    private Map<String, Object> history(MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = requireCommunity(params);
        if (community == null) {
            return authError();
        }
        long peerId = parseLong(first(params, "peer_id"), 0);
        int offset = parseInt(first(params, "offset"), 0);
        int count = parseInt(first(params, "count"), 50);
        return Map.of("response", store.history(community, peerId, offset, count));
    }

    private Map<String, Object> markRead(MultiValueMap<String, String> params) {
        CommunityMessagesStore.Community community = requireCommunity(params);
        if (community == null) {
            return authError();
        }
        store.markAsRead(community, parseLong(first(params, "peer_id"), 0));
        return Map.of("response", 1);
    }

    private CommunityMessagesStore.Community requireCommunity(MultiValueMap<String, String> params) {
        return store.findByToken(first(params, "access_token"));
    }

    private static Map<String, Object> authError() {
        return Map.of("error", Map.of("error_code", 27, "error_msg", "Group authorization failed"));
    }

    boolean isAllowedMessagesRedirect(String redirectUri) {
        try {
            URI uri = URI.create(redirectUri);
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return false;
            }
            String path = uri.getPath() == null ? "" : uri.getPath();
            boolean messagesCallback = path.matches(".*/app/[^/]+/messages/callback/?");
            boolean channelCallback = path.matches(".*/app/[^/]+/channels/connect/vk/callback/?")
                    || path.equals("/channels/connect/vk/callback")
                    || path.equals("/channels/connect/vk/callback/");
            if (!messagesCallback && !channelCallback) {
                return false;
            }
            String origin = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            for (String allowed : connectProperties.allowedAppBaseUrls()) {
                if (origin.equalsIgnoreCase(allowed) || redirectUri.startsWith(allowed + "/")) {
                    return true;
                }
            }
            return "localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String first(MultiValueMap<String, String> params, String key) {
        List<String> values = params.get(key);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return raw == null ? fallback : Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long parseLong(String raw, long fallback) {
        try {
            return raw == null ? fallback : Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
