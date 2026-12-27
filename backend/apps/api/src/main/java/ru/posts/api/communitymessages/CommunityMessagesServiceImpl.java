package ru.posts.api.communitymessages;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.channel.ChannelProperties;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.auth.AuthDtos;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;
import ru.posts.api.workspace.AuditRecorder;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.VkCommunityMessageConnectionEntity;
import ru.posts.persistence.entity.VkCommunityMessageOauthStateEntity;
import ru.posts.persistence.repository.VkCommunityMessageConnectionRepository;
import ru.posts.persistence.repository.VkCommunityMessageOauthStateRepository;

/**
 * VK community inbox. Tokens live in {@code vk_community_message_connections} and never overwrite
 * publishing channel credentials.
 */
@Service
@Profile("!openapi")
public class CommunityMessagesServiceImpl implements CommunityMessagesService {

    static final int MAX_GROUPS_PER_OAUTH_BATCH = 15;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final WorkspaceAccessService access;
    private final VkCommunityMessageConnectionRepository connections;
    private final VkCommunityMessageOauthStateRepository oauthStates;
    private final WorkspaceTokenVault tokenVault;
    private final VkCommunityMessagesClient vk;
    private final ChannelProperties properties;
    private final AuditRecorder auditRecorder;

    public CommunityMessagesServiceImpl(
            WorkspaceAccessService access,
            VkCommunityMessageConnectionRepository connections,
            VkCommunityMessageOauthStateRepository oauthStates,
            WorkspaceTokenVault tokenVault,
            VkCommunityMessagesClient vk,
            ChannelProperties properties,
            AuditRecorder auditRecorder) {
        this.access = access;
        this.connections = connections;
        this.oauthStates = oauthStates;
        this.tokenVault = tokenVault;
        this.vk = vk;
        this.properties = properties;
        this.auditRecorder = auditRecorder;
    }

    @Override
    @Transactional(readOnly = true)
    public CommunityMessagesDtos.CommunityMessageConnectionList listCommunities(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        List<CommunityMessagesDtos.CommunityMessageConnection> items =
                connections.findByWorkspaceIdOrderByTitleAsc(workspaceId).stream()
                        .map(this::toDto)
                        .toList();
        int unread = 0;
        for (VkCommunityMessageConnectionEntity row : connections.findByWorkspaceIdOrderByTitleAsc(workspaceId)) {
            if (!"active".equals(row.getStatus())) {
                continue;
            }
            try {
                JsonNode response = vk.call(
                        token(row),
                        "messages.getConversations",
                        Map.of("count", "1", "filter", "unread", "extended", "1"),
                        rateKey(row));
                unread += response.path("unread_count").asInt(0);
            } catch (ApiException ex) {
                // Listing communities still succeeds if one inbox is temporarily unavailable.
            }
        }
        return new CommunityMessagesDtos.CommunityMessageConnectionList(items, unread);
    }

    @Override
    @Transactional
    public CommunityMessagesDtos.CommunityMessageConnection connect(
            UUID userId,
            UUID workspaceId,
            CommunityMessagesDtos.ConnectCommunityMessagesRequest request,
            ClientRequestContext ctx) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        String accessToken =
                request.accessToken() == null ? "" : request.accessToken().trim();
        if (accessToken.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Вставьте ключ сообщества");
        }
        CommunityIdentity identity = resolveCommunity(accessToken, workspaceId);
        VkCommunityMessageConnectionEntity row = connections
                .findByWorkspaceIdAndVkGroupId(workspaceId, identity.groupId())
                .orElseGet(VkCommunityMessageConnectionEntity::new);
        Instant now = Instant.now();
        if (row.getId() == null) {
            row.setCreatedAt(now);
        }
        row.setWorkspaceId(workspaceId);
        row.setVkGroupId(identity.groupId());
        row.setTitle(identity.title());
        row.setScreenName(identity.screenName());
        row.setAvatarUrl(identity.avatarUrl());
        row.setTokenEnc(tokenVault.seal(workspaceId, accessToken));
        row.setStatus("active");
        row.setConnectedBy(userId);
        row.setUpdatedAt(now);
        connections.save(row);
        auditRecorder.record(
                workspaceId,
                userId,
                "community_messages.connect",
                "vk_community_message_connection",
                row.getId(),
                Map.of("vkGroupId", identity.groupId(), "title", identity.title()),
                ctx == null ? null : ctx.ip());
        return toDto(row);
    }

    @Override
    @Transactional
    public AuthDtos.MessageResponse disconnect(
            UUID userId, UUID workspaceId, UUID connectionId, ClientRequestContext ctx) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        VkCommunityMessageConnectionEntity row = requireConnection(workspaceId, connectionId);
        connections.delete(row);
        auditRecorder.record(
                workspaceId,
                userId,
                "community_messages.disconnect",
                "vk_community_message_connection",
                connectionId,
                Map.of("vkGroupId", row.getVkGroupId()),
                ctx == null ? null : ctx.ip());
        return new AuthDtos.MessageResponse("ok");
    }

    @Override
    @Transactional
    public CommunityMessagesDtos.CommunityMessagesOauthStartResponse startOauth(
            UUID userId, UUID workspaceId, CommunityMessagesDtos.CommunityMessagesOauthStartRequest request) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        String requestedRedirect =
                request.redirectUri() == null ? "" : request.redirectUri().trim();
        if (!isAllowedRedirect(requestedRedirect, workspaceId)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Некорректный адрес возврата OAuth");
        }
        // VK rejects unregistered redirect_uri values. Community messages must use the same URI as
        // channel connect, which is already configured in the VK application.
        String redirectUri = properties.communityMessagesOauthRedirectUri(workspaceId);
        List<Long> groupIds = resolveOauthGroupIds(request);
        if (groupIds.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Укажите ID сообщества VK для входа через OAuth");
        }
        if (groupIds.size() > MAX_GROUPS_PER_OAUTH_BATCH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "За один шаг OAuth можно подключить не больше 15 сообществ");
        }
        String state = randomState();
        VkCommunityMessageOauthStateEntity row = new VkCommunityMessageOauthStateEntity();
        row.setState(state);
        row.setWorkspaceId(workspaceId);
        row.setUserId(userId);
        row.setRedirectUri(redirectUri);
        row.setCreatedAt(Instant.now());
        row.setExpiresAt(Instant.now().plusSeconds(600));
        oauthStates.save(row);
        return new CommunityMessagesDtos.CommunityMessagesOauthStartResponse(
                authorizationUrl(redirectUri, state, groupIds), state);
    }

    @Override
    @Transactional
    public CommunityMessagesDtos.CommunityMessageConnection finishOauth(
            UUID userId,
            UUID workspaceId,
            CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest request,
            ClientRequestContext ctx) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        VkCommunityMessageOauthStateEntity state = oauthStates
                .findById(request.state())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Сессия подключения устарела"));
        oauthStates.delete(state);
        if (!workspaceId.equals(state.getWorkspaceId()) || !userId.equals(state.getUserId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ProblemCodes.FORBIDDEN, "Сессия подключения недействительна");
        }
        if (state.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Сессия подключения устарела");
        }
        List<String> tokens = resolveOauthTokens(request);
        if (tokens.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "VK не вернул ключ доступа сообщества");
        }
        if (tokens.size() > MAX_GROUPS_PER_OAUTH_BATCH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "За один шаг OAuth можно подключить не больше 15 сообществ");
        }
        CommunityMessagesDtos.CommunityMessageConnection first = null;
        for (String accessToken : tokens) {
            CommunityMessagesDtos.CommunityMessageConnection connected = connect(
                    userId, workspaceId, new CommunityMessagesDtos.ConnectCommunityMessagesRequest(accessToken), ctx);
            if (first == null) {
                first = connected;
            }
        }
        return first;
    }

    @Override
    @Transactional(readOnly = true)
    public CommunityMessagesDtos.CommunityConversationList listConversations(
            UUID userId, UUID workspaceId, UUID connectionId, String filter, Integer offset, Integer count) {
        access.requirePermission(workspaceId, userId, "channels.view");
        VkCommunityMessageConnectionEntity row = requireActive(workspaceId, connectionId);
        int pageSize = count == null ? 40 : Math.min(Math.max(count, 1), 200);
        int pageOffset = offset == null ? 0 : Math.max(offset, 0);
        boolean unreadOnly = "unread".equalsIgnoreCase(filter);
        JsonNode response = fetchConversations(row, unreadOnly ? "unread" : "all", pageOffset, pageSize);
        List<CommunityMessagesDtos.CommunityConversation> items = parseConversations(response);
        if (!unreadOnly && pageOffset == 0) {
            // Unread threads can sit outside the latest page. Pull them in and keep them on top.
            try {
                JsonNode unreadResponse = fetchConversations(row, "unread", 0, Math.max(pageSize, 200));
                items = mergeUnreadFirst(parseConversations(unreadResponse), items);
            } catch (ApiException ex) {
                // The main list still succeeds if the unread page is temporarily unavailable.
            }
        }
        items = sortUnreadFirst(items);
        return new CommunityMessagesDtos.CommunityConversationList(
                items,
                response.path("unread_count").asInt(0),
                response.path("count").asInt(items.size()));
    }

    private JsonNode fetchConversations(
            VkCommunityMessageConnectionEntity row, String vkFilter, int pageOffset, int pageSize) {
        return vk.call(
                token(row),
                "messages.getConversations",
                Map.of(
                        "extended",
                        "1",
                        "count",
                        Integer.toString(pageSize),
                        "offset",
                        Integer.toString(pageOffset),
                        "filter",
                        vkFilter),
                rateKey(row));
    }

    private List<CommunityMessagesDtos.CommunityConversation> parseConversations(JsonNode response) {
        Map<Long, JsonNode> profiles = indexById(response.path("profiles"));
        Map<Long, JsonNode> groups = indexById(response.path("groups"));
        List<CommunityMessagesDtos.CommunityConversation> items = new ArrayList<>();
        for (JsonNode item : response.path("items")) {
            JsonNode conversation = item.path("conversation");
            JsonNode last = item.path("last_message");
            long peerId = conversation.path("peer").path("id").asLong(0);
            if (peerId == 0) {
                continue;
            }
            items.add(new CommunityMessagesDtos.CommunityConversation(
                    peerId,
                    peerTitle(peerId, profiles, groups),
                    peerAvatar(peerId, profiles, groups),
                    last.path("text").asText(""),
                    instantFromEpoch(last.path("date").asLong(0)),
                    conversation
                            .path("unread_count")
                            .asInt(item.path("unread_count").asInt(0))));
        }
        return items;
    }

    static List<CommunityMessagesDtos.CommunityConversation> mergeUnreadFirst(
            List<CommunityMessagesDtos.CommunityConversation> unread,
            List<CommunityMessagesDtos.CommunityConversation> latest) {
        Map<Long, CommunityMessagesDtos.CommunityConversation> merged = new LinkedHashMap<>();
        for (CommunityMessagesDtos.CommunityConversation item : unread) {
            merged.put(item.peerId(), item);
        }
        for (CommunityMessagesDtos.CommunityConversation item : latest) {
            merged.putIfAbsent(item.peerId(), item);
        }
        return new ArrayList<>(merged.values());
    }

    static List<CommunityMessagesDtos.CommunityConversation> sortUnreadFirst(
            List<CommunityMessagesDtos.CommunityConversation> items) {
        List<CommunityMessagesDtos.CommunityConversation> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing((CommunityMessagesDtos.CommunityConversation item) -> item.unreadCount() > 0)
                .reversed()
                .thenComparing(
                        CommunityMessagesDtos.CommunityConversation::lastMessageAt,
                        Comparator.nullsLast(Comparator.reverseOrder())));
        return sorted;
    }

    @Override
    @Transactional(readOnly = true)
    public CommunityMessagesDtos.CommunityChatHistory history(
            UUID userId, UUID workspaceId, UUID connectionId, long peerId, Integer offset, Integer count) {
        access.requirePermission(workspaceId, userId, "channels.view");
        VkCommunityMessageConnectionEntity row = requireActive(workspaceId, connectionId);
        int pageSize = count == null ? 50 : Math.min(Math.max(count, 1), 200);
        int pageOffset = offset == null ? 0 : Math.max(offset, 0);
        JsonNode response = vk.call(
                token(row),
                "messages.getHistory",
                Map.of(
                        "peer_id",
                        Long.toString(peerId),
                        "count",
                        Integer.toString(pageSize),
                        "offset",
                        Integer.toString(pageOffset),
                        "extended",
                        "1",
                        "rev",
                        "0"),
                rateKey(row));
        Map<Long, JsonNode> profiles = indexById(response.path("profiles"));
        Map<Long, JsonNode> groups = indexById(response.path("groups"));
        List<CommunityMessagesDtos.CommunityChatMessage> items = new ArrayList<>();
        for (JsonNode message : response.path("items")) {
            long fromId = message.path("from_id").asLong(0);
            boolean outgoing = message.path("out").asInt(0) == 1 || fromId == -row.getVkGroupId();
            items.add(new CommunityMessagesDtos.CommunityChatMessage(
                    message.path("id").asLong(0),
                    message.path("peer_id").asLong(peerId),
                    fromId,
                    outgoing,
                    message.path("text").asText(""),
                    instantFromEpoch(message.path("date").asLong(0)),
                    outgoing ? row.getTitle() : peerTitle(fromId, profiles, groups),
                    outgoing ? row.getAvatarUrl() : peerAvatar(fromId, profiles, groups)));
        }
        items.sort((a, b) -> a.sentAt().compareTo(b.sentAt()));
        return new CommunityMessagesDtos.CommunityChatHistory(
                items, response.path("count").asInt(items.size()));
    }

    @Override
    @Transactional
    public CommunityMessagesDtos.SendCommunityMessageResponse send(
            UUID userId,
            UUID workspaceId,
            UUID connectionId,
            long peerId,
            CommunityMessagesDtos.SendCommunityMessageRequest request) {
        access.requirePermission(workspaceId, userId, "posts.create");
        VkCommunityMessageConnectionEntity row = requireActive(workspaceId, connectionId);
        String text = request.text() == null ? "" : request.text().trim();
        if (text.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Введите текст ответа");
        }
        int randomId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        JsonNode response = vk.call(
                token(row),
                "messages.send",
                Map.of("peer_id", Long.toString(peerId), "message", text, "random_id", Integer.toString(randomId)),
                rateKey(row));
        long messageId = response.isNumber()
                ? response.asLong()
                : response.path("message_id").asLong(0);
        return new CommunityMessagesDtos.SendCommunityMessageResponse(messageId, peerId);
    }

    @Override
    @Transactional
    public AuthDtos.MessageResponse markRead(UUID userId, UUID workspaceId, UUID connectionId, long peerId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        VkCommunityMessageConnectionEntity row = requireActive(workspaceId, connectionId);
        vk.call(token(row), "messages.markAsRead", Map.of("peer_id", Long.toString(peerId)), rateKey(row));
        return new AuthDtos.MessageResponse("ok");
    }

    private CommunityIdentity resolveCommunity(String accessToken, UUID workspaceId) {
        String rateKey = "vk-community-connect:" + workspaceId;
        JsonNode permissions;
        try {
            permissions = vk.call(accessToken, "groups.getTokenPermissions", Map.of(), rateKey);
        } catch (ApiException ex) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.INVALID_TOKEN,
                    "Нужен ключ доступа сообщества VK с правом messages. Ключ канала публикации не подходит.");
        }
        if (!hasMessagesPermission(permissions)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.INSUFFICIENT_PERMISSIONS,
                    "У ключа сообщества нет права messages. Создайте ключ заново и отметьте сообщения.");
        }
        JsonNode groupResponse =
                vk.call(accessToken, "groups.getById", Map.of("fields", "photo_100,screen_name"), rateKey);
        JsonNode group = firstGroup(groupResponse);
        if (group == null || group.path("id").asLong(0) <= 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.INVALID_TOKEN,
                    "Не удалось определить сообщество по ключу доступа.");
        }
        // Probe inbox access so a token without working messages API is rejected before save.
        vk.call(accessToken, "messages.getConversations", Map.of("count", "1", "extended", "0"), rateKey);
        String title = textOr(group, "name", "Сообщество " + group.path("id").asLong());
        return new CommunityIdentity(
                group.path("id").asLong(),
                title,
                textOrNull(group, "screen_name"),
                firstNonBlank(textOrNull(group, "photo_100"), textOrNull(group, "photo_50")));
    }

    private static boolean hasMessagesPermission(JsonNode permissions) {
        if (permissions == null || permissions.isMissingNode()) {
            return false;
        }
        JsonNode list = permissions.path("permissions");
        if (list.isArray()) {
            for (JsonNode item : list) {
                if ("messages".equalsIgnoreCase(item.path("name").asText())) {
                    return true;
                }
            }
        }
        int mask = permissions.path("mask").asInt(0);
        return (mask & 4096) != 0;
    }

    private static JsonNode firstGroup(JsonNode response) {
        if (response == null || response.isMissingNode()) {
            return null;
        }
        if (response.isArray() && response.size() > 0) {
            return response.get(0);
        }
        JsonNode groups = response.path("groups");
        if (groups.isArray() && groups.size() > 0) {
            return groups.get(0);
        }
        JsonNode items = response.path("items");
        if (items.isArray() && items.size() > 0) {
            return items.get(0);
        }
        return null;
    }

    private VkCommunityMessageConnectionEntity requireConnection(UUID workspaceId, UUID connectionId) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(
                        () -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Сообщество не найдено"));
    }

    private VkCommunityMessageConnectionEntity requireActive(UUID workspaceId, UUID connectionId) {
        VkCommunityMessageConnectionEntity row = requireConnection(workspaceId, connectionId);
        if (!"active".equals(row.getStatus())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CHANNEL_REAUTH_REQUIRED,
                    "Переподключите сообщество, чтобы читать сообщения.");
        }
        return row;
    }

    private String token(VkCommunityMessageConnectionEntity row) {
        String token = tokenVault.unseal(row.getWorkspaceId(), row.getTokenEnc());
        if (token == null || token.isBlank()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CHANNEL_REAUTH_REQUIRED,
                    "Ключ сообщества недоступен. Подключите сообщество заново.");
        }
        return token;
    }

    private CommunityMessagesDtos.CommunityMessageConnection toDto(VkCommunityMessageConnectionEntity row) {
        return new CommunityMessagesDtos.CommunityMessageConnection(
                row.getId(),
                row.getWorkspaceId(),
                row.getVkGroupId(),
                row.getTitle(),
                row.getScreenName(),
                row.getAvatarUrl(),
                row.getStatus(),
                row.getCreatedAt(),
                row.getUpdatedAt());
    }

    static List<Long> resolveOauthGroupIds(CommunityMessagesDtos.CommunityMessagesOauthStartRequest request) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        if (request.vkGroupIds() != null) {
            for (Long groupId : request.vkGroupIds()) {
                if (groupId == null || groupId <= 0) {
                    throw new ApiException(
                            HttpStatus.BAD_REQUEST,
                            ProblemCodes.VALIDATION_FAILED,
                            "Укажите ID сообщества VK для входа через OAuth");
                }
                ids.add(groupId);
            }
        }
        if (request.vkGroupId() != null) {
            if (request.vkGroupId() <= 0) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        ProblemCodes.VALIDATION_FAILED,
                        "Укажите ID сообщества VK для входа через OAuth");
            }
            ids.add(request.vkGroupId());
        }
        return List.copyOf(ids);
    }

    static List<String> resolveOauthTokens(CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest request) {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        if (request.accessToken() != null && !request.accessToken().isBlank()) {
            tokens.add(request.accessToken().trim());
        }
        if (request.accessTokens() != null) {
            for (String accessToken : request.accessTokens()) {
                if (accessToken != null && !accessToken.isBlank()) {
                    tokens.add(accessToken.trim());
                }
            }
        }
        return List.copyOf(tokens);
    }

    private String authorizationUrl(String redirectUri, String state, List<Long> groupIds) {
        String encodedRedirect = URLEncoder.encode(redirectUri, StandardCharsets.UTF_8);
        String encodedState = URLEncoder.encode(state, StandardCharsets.UTF_8);
        String encodedGroupIds = groupIds.stream()
                .map(String::valueOf)
                .reduce((left, right) -> left + "," + right)
                .orElse("");
        if (!properties.vkIdMode()) {
            String url = trimSlash(properties.socialPublicBaseUrl())
                    + "/oauth/vk/community/authorize?redirect_uri="
                    + encodedRedirect
                    + "&state="
                    + encodedState
                    + "&scope=messages&response_type=token";
            return url + "&group_ids=" + encodedGroupIds;
        }
        return "https://oauth.vk.com/authorize?client_id="
                + URLEncoder.encode(properties.vkClientId(), StandardCharsets.UTF_8)
                + "&display=page&redirect_uri="
                + encodedRedirect
                + "&scope=messages&response_type=token&v="
                + URLEncoder.encode(properties.vkApiVersion(), StandardCharsets.UTF_8)
                + "&state="
                + encodedState
                + "&group_ids="
                + encodedGroupIds;
    }

    private boolean isAllowedRedirect(String redirectUri, UUID workspaceId) {
        try {
            URI uri = URI.create(redirectUri);
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return false;
            }
            String path = uri.getPath() == null ? "" : uri.getPath();
            String messagesCallback = "/app/" + workspaceId + "/messages/callback";
            String channelCallback = "/app/" + workspaceId + "/channels/connect/vk/callback";
            boolean knownPath = path.equals(messagesCallback)
                    || path.equals(messagesCallback + "/")
                    || path.equals(channelCallback)
                    || path.equals(channelCallback + "/")
                    || path.equals("/channels/connect/vk/callback")
                    || path.equals("/channels/connect/vk/callback/");
            if (!knownPath && !matchesConfiguredRedirect(redirectUri)) {
                return false;
            }
            if (matchesConfiguredRedirect(redirectUri)) {
                return true;
            }
            URI app = URI.create(properties.appBaseUrl());
            return uri.getHost() != null && uri.getHost().equalsIgnoreCase(app.getHost());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private boolean matchesConfiguredRedirect(String redirectUri) {
        String configured = properties.vkRedirectUri();
        return configured != null && !configured.isBlank() && configured.equals(redirectUri);
    }

    private static Map<Long, JsonNode> indexById(JsonNode array) {
        Map<Long, JsonNode> map = new HashMap<>();
        if (array != null && array.isArray()) {
            for (JsonNode node : array) {
                long id = node.path("id").asLong(0);
                if (id != 0) {
                    map.put(id, node);
                }
            }
        }
        return map;
    }

    private static String peerTitle(long peerId, Map<Long, JsonNode> profiles, Map<Long, JsonNode> groups) {
        if (peerId > 0) {
            JsonNode profile = profiles.get(peerId);
            if (profile != null) {
                String first = profile.path("first_name").asText("");
                String last = profile.path("last_name").asText("");
                String name = (first + " " + last).trim();
                if (!name.isBlank()) {
                    return name;
                }
            }
            return "Пользователь " + peerId;
        }
        long groupId = Math.abs(peerId);
        JsonNode group = groups.get(groupId);
        if (group != null && !group.path("name").asText("").isBlank()) {
            return group.path("name").asText();
        }
        return "Диалог " + peerId;
    }

    private static String peerAvatar(long peerId, Map<Long, JsonNode> profiles, Map<Long, JsonNode> groups) {
        JsonNode node = peerId > 0 ? profiles.get(peerId) : groups.get(Math.abs(peerId));
        if (node == null) {
            return null;
        }
        String photo = textOrNull(node, "photo_100");
        return photo != null ? photo : textOrNull(node, "photo_50");
    }

    private static Instant instantFromEpoch(long epochSeconds) {
        return epochSeconds <= 0 ? Instant.EPOCH : Instant.ofEpochSecond(epochSeconds);
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        String value = textOrNull(node, field);
        return value == null ? fallback : value;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String value = node.get(field).asText();
        return value == null || value.isBlank() ? null : value;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null ? first : second;
    }

    private static String rateKey(VkCommunityMessageConnectionEntity row) {
        return "vk-community-messages:" + row.getId();
    }

    private static String randomState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://127.0.0.1:8090";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private record CommunityIdentity(long groupId, String title, String screenName, String avatarUrl) {}
}
