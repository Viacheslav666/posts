package ru.posts.api.channel;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.common.log.SecretRedactor;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.SocialApiException;

/** HTTP client for OAuth / permission checks against social APIs or the QA emulator. */
@Component
public class SocialConnectClient {

    private static final Logger log = LoggerFactory.getLogger(SocialConnectClient.class);

    /** VK {@code groups.get} returns at most 1000 communities per request. */
    static final int VK_GROUPS_PAGE_SIZE = 1000;

    /**
     * Managed communities: administrator, editor, and moderator. {@code editor} already includes
     * admins, {@code moder} includes admins and editors; listing all three keeps the union explicit.
     */
    static final String VK_GROUPS_MANAGED_FILTER = "admin,editor,moder";

    /** Protective cap while paging {@code groups.get}; tariff/storage still use {@link ChannelTechnicalLimit}. */
    static final int VK_GROUPS_FETCH_CAP = 10_000;

    static final long VK_GROUPS_PAGE_DELAY_MS = 350L;
    static final int VK_GROUPS_MAX_ATTEMPTS = 4;

    private final RestClient socialClient;
    private final RestClient vkApiClient;
    private final ChannelProperties properties;
    private final ApiCallThrottle vkThrottle;
    private final LongConsumer sleeper;

    public SocialConnectClient(ChannelProperties properties) {
        this(properties, ApiCallThrottle.NONE);
    }

    @Autowired
    public SocialConnectClient(ChannelProperties properties, ObjectProvider<ApiCallThrottle> vkThrottle) {
        this(
                properties,
                vkThrottle == null ? ApiCallThrottle.NONE : vkThrottle.getIfAvailable(() -> ApiCallThrottle.NONE));
    }

    SocialConnectClient(ChannelProperties properties, ApiCallThrottle vkThrottle) {
        this(properties, vkThrottle, SocialConnectClient::sleepQuietly);
    }

    SocialConnectClient(ChannelProperties properties, ApiCallThrottle vkThrottle, LongConsumer sleeper) {
        this.properties = properties;
        this.vkThrottle = vkThrottle == null ? ApiCallThrottle.NONE : vkThrottle;
        this.sleeper = sleeper == null ? SocialConnectClient::sleepQuietly : sleeper;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.socialClient = RestClient.builder()
                .baseUrl(trimSlash(properties.socialBaseUrl()))
                .requestFactory(factory)
                .build();
        this.vkApiClient = RestClient.builder()
                .baseUrl(trimSlash(properties.vkApiBaseUrl()))
                .requestFactory(factory)
                .build();
    }

    @SuppressWarnings("ArrayRecordComponent")
    public record OAuthToken(
            String accessToken,
            String refreshToken,
            Instant expiresAt,
            String externalUserId,
            String displayName,
            String[] scopes) {

        public OAuthToken(
                String accessToken, String refreshToken, Instant expiresAt, String externalUserId, String displayName) {
            this(accessToken, refreshToken, expiresAt, externalUserId, displayName, null);
        }
    }

    public record RemoteChannel(
            String externalId,
            String type,
            String title,
            String avatarUrl,
            String username,
            boolean admin,
            String groupToken) {}

    public record BotPermissionCheck(boolean ok, String reason, String title, String type, String username) {}

    public OAuthToken exchangeVk(String code, String codeVerifier, String redirectUri, String deviceId, String state) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "authorization_code");
        fields.put("code", code);
        fields.put("code_verifier", codeVerifier == null ? "" : codeVerifier);
        fields.put("redirect_uri", redirectUri);
        fields.put("client_id", properties.vkClientId());
        if (properties.vkIdMode()) {
            fields.put("device_id", deviceId == null ? "" : deviceId);
            fields.put("state", state == null ? "" : state);
        } else {
            fields.put("client_secret", properties.vkClientSecret());
        }
        JsonNode body = postForm("vk", resolveTokenUri(), fields);
        if (properties.vkIdMode()) {
            validateReturnedState(body, state);
        }
        OAuthToken token = parseOAuth(body, "vk");
        if (token.displayName() == null || token.displayName().startsWith("vk-user-")) {
            String name = fetchVkUserDisplayName(token.accessToken(), vkUserKey(token.externalUserId()));
            if (name != null) {
                return new OAuthToken(
                        token.accessToken(),
                        token.refreshToken(),
                        token.expiresAt(),
                        token.externalUserId(),
                        name,
                        token.scopes());
            }
        }
        return token;
    }

    public List<RemoteChannel> listVkAdminTargets(String accessToken) {
        return listVkAdminTargets(accessToken, null);
    }

    public List<RemoteChannel> listVkAdminTargets(String accessToken, String rateLimitKey) {
        List<RemoteChannel> channels = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int offset = 0;
        int totalCount = 0;
        boolean lastPageFull = true;
        boolean firstPage = true;
        while (channels.size() < VK_GROUPS_FETCH_CAP && (totalCount == 0 || offset < totalCount || lastPageFull)) {
            if (!firstPage) {
                sleeper.accept(VK_GROUPS_PAGE_DELAY_MS);
            }
            firstPage = false;
            JsonNode body = fetchVkGroupsPage(accessToken, rateLimitKey, offset);
            int count = body == null ? 0 : body.path("response").path("count").asInt(0);
            if (count > 0) {
                totalCount = count;
            }
            JsonNode items = body == null ? null : body.path("response").path("items");
            int itemCount = items != null && items.isArray() ? items.size() : 0;
            List<RemoteChannel> page = parseVkGroups(body);
            int newUniqueCount = 0;
            for (RemoteChannel channel : page) {
                if (channels.size() >= VK_GROUPS_FETCH_CAP) {
                    break;
                }
                if (channel.externalId() != null && !seen.add(channel.externalId())) {
                    continue;
                }
                channels.add(channel);
                newUniqueCount++;
            }
            log.info(
                    "VK groups.get page offset={} totalCount={} itemsCount={} newUniqueCount={}",
                    offset,
                    totalCount,
                    itemCount,
                    newUniqueCount);
            lastPageFull = itemCount >= VK_GROUPS_PAGE_SIZE;
            if (itemCount == 0 || newUniqueCount == 0) {
                break;
            }
            offset += VK_GROUPS_PAGE_SIZE;
            // VK may drop a few rows inside a page, so a short page is not the end of the list.
            // Keep going while offset is still below count, or after a full page when count was capped.
            if (totalCount > 0 && offset >= totalCount && !lastPageFull) {
                break;
            }
        }
        if (properties.vkIdMode() && channels.stream().noneMatch(c -> "profile".equals(c.type()))) {
            String profileName = fetchVkUserDisplayName(accessToken, rateLimitKey);
            if (profileName != null) {
                String userId = fetchVkUserId(accessToken, rateLimitKey);
                if (userId != null) {
                    channels.add(new RemoteChannel(userId, "profile", profileName, null, null, true, null));
                }
            }
        }
        return channels;
    }

    private JsonNode fetchVkGroupsPage(String accessToken, String rateLimitKey, int offset) {
        ApiException lastRateLimit = null;
        for (int attempt = 1; attempt <= VK_GROUPS_MAX_ATTEMPTS; attempt++) {
            try {
                acquireVk(rateLimitKey, "groups.get");
            } catch (ApiException ex) {
                if (!ProblemCodes.RATE_LIMITED.equals(ex.getCode()) || attempt == VK_GROUPS_MAX_ATTEMPTS) {
                    throw ex;
                }
                lastRateLimit = ex;
                sleeper.accept(VK_GROUPS_PAGE_DELAY_MS * attempt);
                continue;
            }
            JsonNode body = requestVkGroupsPage(accessToken, offset);
            if (body != null && body.has("error")) {
                int code = body.path("error").path("error_code").asInt(0);
                if (isRetryableVkRateLimit(code) && attempt < VK_GROUPS_MAX_ATTEMPTS) {
                    log.warn("VK groups.get rate limit code={} attempt={}, retrying", code, attempt);
                    sleeper.accept(VK_GROUPS_PAGE_DELAY_MS * attempt);
                    lastRateLimit = new ApiException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            ProblemCodes.RATE_LIMITED,
                            "Слишком много запросов к VK. Повторите через несколько секунд.");
                    continue;
                }
                throw new ApiException(
                        HttpStatus.BAD_GATEWAY,
                        ProblemCodes.VALIDATION_FAILED,
                        "Не удалось загрузить список сообществ VK");
            }
            return body;
        }
        throw lastRateLimit == null
                ? new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        ProblemCodes.RATE_LIMITED,
                        "Слишком много запросов к VK. Повторите через несколько секунд.")
                : lastRateLimit;
    }

    private JsonNode requestVkGroupsPage(String accessToken, int offset) {
        if (properties.vkIdMode()) {
            return vkApiForm("/method/groups.get", vkGroupsPageParams(accessToken, offset));
        }
        return socialClient
                .get()
                .uri(uriBuilder -> uriBuilder
                        .path("/method/groups.get")
                        .queryParam("access_token", accessToken)
                        .queryParam("extended", "1")
                        .queryParam("filter", VK_GROUPS_MANAGED_FILTER)
                        .queryParam("count", Integer.toString(VK_GROUPS_PAGE_SIZE))
                        .queryParam("offset", Integer.toString(offset))
                        .build())
                .retrieve()
                .body(JsonNode.class);
    }

    static boolean isRetryableVkRateLimit(int code) {
        return code == 6 || code == 9 || code == 29;
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ProblemCodes.RATE_LIMITED, "Запрос к VK прерван");
        }
    }

    public OAuthToken exchangeOk(String code, String redirectUri) {
        JsonNode body = postForm(
                "ok",
                properties.okTokenUri(),
                Map.of(
                        "grant_type",
                        "authorization_code",
                        "code",
                        code,
                        "redirect_uri",
                        redirectUri,
                        "client_id",
                        properties.okClientId(),
                        "client_secret",
                        properties.okClientSecret()));
        return parseOAuth(body, "ok");
    }

    public List<RemoteChannel> listOkAdminGroups(String accessToken) {
        JsonNode body = socialClient
                .get()
                .uri(uriBuilder -> uriBuilder
                        .path("/ok/fb.do")
                        .queryParam("method", "group.getUserGroupsByIds")
                        .queryParam("access_token", accessToken)
                        .build())
                .retrieve()
                .body(JsonNode.class);
        return parseOkGroups(body);
    }

    public BotPermissionCheck checkTelegram(String botToken, String usernameOrChatId) {
        try {
            JsonNode body = socialClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/bot{token}/getChat")
                            .queryParam("chat_id", usernameOrChatId)
                            .build(botToken))
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || !body.path("ok").asBoolean(false)) {
                return new BotPermissionCheck(false, "chat_not_found", null, null, null);
            }
            JsonNode chat = body.path("result");
            String chatId = chat.path("id").asText(null);
            JsonNode member = socialClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/bot{token}/getChatMember")
                            .queryParam("chat_id", chatId)
                            .build(botToken))
                    .retrieve()
                    .body(JsonNode.class);
            boolean canPost = member != null
                    && member.path("ok").asBoolean(false)
                    && member.path("result").path("can_post_messages").asBoolean(false);
            if (!canPost) {
                String status = member == null
                        ? "unknown"
                        : member.path("result").path("status").asText("unknown");
                return new BotPermissionCheck(
                        false,
                        "Bot lacks can_post_messages (status=" + status
                                + "). Add the bot as channel admin with post rights.",
                        text(chat, "title"),
                        text(chat, "type"),
                        text(chat, "username"));
            }
            return new BotPermissionCheck(
                    true, null, text(chat, "title"), mapTgType(text(chat, "type")), text(chat, "username"));
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 400 || ex.getStatusCode().value() == 404) {
                return new BotPermissionCheck(false, "chat_not_found", null, null, null);
            }
            throw ex;
        }
    }

    public BotPermissionCheck checkMax(String botToken, String usernameOrChatId) {
        try {
            JsonNode body = socialClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/max/chats/{chatId}")
                            .queryParam("access_token", botToken)
                            .build(usernameOrChatId.startsWith("@") ? usernameOrChatId.substring(1) : usernameOrChatId))
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || (body.has("error") && !body.path("error").isMissingNode())) {
                return new BotPermissionCheck(false, "chat_not_found", null, null, null);
            }
            boolean canWrite = body.path("can_write").asBoolean(false)
                    || body.path("permissions").path("write").asBoolean(false);
            if (!canWrite) {
                return new BotPermissionCheck(
                        false,
                        "Max bot lacks write permissions. Grant admin/publish rights in the channel.",
                        text(body, "title"),
                        text(body, "type"),
                        text(body, "username"));
            }
            return new BotPermissionCheck(
                    true, null, text(body, "title"), mapMaxType(text(body, "type")), text(body, "username"));
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 403) {
                return new BotPermissionCheck(
                        false,
                        "Max bot lacks write permissions. Grant admin/publish rights in the channel.",
                        null,
                        null,
                        null);
            }
            if (ex.getStatusCode().value() == 404) {
                return new BotPermissionCheck(false, "chat_not_found", null, null, null);
            }
            throw ex;
        }
    }

    public record VkCallResult(boolean ok, Integer errorCode, String errorMsg) {}

    public VkCallResult callVk(String method, Map<String, String> params) {
        return callVk(method, params, null);
    }

    public VkCallResult callVk(String method, Map<String, String> params, String rateLimitKey) {
        acquireVk(rateLimitKey, method);
        try {
            JsonNode body = properties.vkIdMode()
                    ? vkApiForm("/method/" + method, params)
                    : socialClient
                            .get()
                            .uri(uriBuilder -> {
                                var builder = uriBuilder.path("/method/" + method);
                                params.forEach(builder::queryParam);
                                return builder.build();
                            })
                            .retrieve()
                            .body(JsonNode.class);
            if (body == null) {
                return new VkCallResult(false, null, "пустой ответ");
            }
            if (body.has("error")) {
                JsonNode error = body.get("error");
                int code = error.path("error_code").asInt(0);
                return new VkCallResult(
                        false, code == 0 ? null : code, error.path("error_msg").asText(""));
            }
            return new VkCallResult(true, null, null);
        } catch (ApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            return new VkCallResult(
                    false,
                    ex.getStatusCode().value() == 401 ? 5 : null,
                    "http " + ex.getStatusCode().value());
        } catch (RuntimeException ex) {
            return new VkCallResult(false, null, "сеть");
        }
    }

    /**
     * Bitmask from {@code account.getAppPermissions}. Empty when VK returns an error or the network call fails.
     * The failure is logged without the token and is not thrown: a missing mask is not a reconnect.
     */
    public OptionalInt vkAppPermissions(String accessToken, String rateLimitKey) {
        try {
            acquireVk(rateLimitKey, "account.getAppPermissions");
            Map<String, String> params = new LinkedHashMap<>();
            params.put("access_token", accessToken);
            params.put("v", properties.vkApiVersion());
            JsonNode body = properties.vkIdMode()
                    ? vkApiForm("/method/account.getAppPermissions", params)
                    : socialClient
                            .get()
                            .uri(uriBuilder -> uriBuilder
                                    .path("/method/account.getAppPermissions")
                                    .queryParam("access_token", accessToken)
                                    .queryParam("v", properties.vkApiVersion())
                                    .build())
                            .retrieve()
                            .body(JsonNode.class);
            if (body == null || body.has("error") || !body.path("response").isNumber()) {
                log.warn("VK account.getAppPermissions unavailable: {}", permissionFailure(body));
                return OptionalInt.empty();
            }
            return OptionalInt.of(body.path("response").asInt());
        } catch (RuntimeException ex) {
            log.warn(
                    "VK account.getAppPermissions unavailable: {}",
                    ex.getClass().getSimpleName());
            return OptionalInt.empty();
        }
    }

    public boolean probeToken(String network, String accessToken, String externalId) {
        try {
            return switch (network) {
                case "vk" -> {
                    boolean profile = isVkProfile(externalId);
                    acquireVk(externalId, profile ? "users.get" : "groups.getById");
                    JsonNode body = properties.vkIdMode()
                            ? vkApiForm(
                                    profile ? "/method/users.get" : "/method/groups.getById",
                                    profile
                                            ? Map.of(
                                                    "access_token",
                                                    accessToken,
                                                    "v",
                                                    properties.vkApiVersion(),
                                                    "user_ids",
                                                    externalId)
                                            : Map.of(
                                                    "access_token",
                                                    accessToken,
                                                    "v",
                                                    properties.vkApiVersion(),
                                                    "group_id",
                                                    externalId.replace("-", "")))
                            : socialClient
                                    .get()
                                    .uri(uriBuilder -> {
                                        if (profile) {
                                            return uriBuilder
                                                    .path("/method/users.get")
                                                    .queryParam("access_token", accessToken)
                                                    .queryParam("user_ids", externalId)
                                                    .build();
                                        }
                                        return uriBuilder
                                                .path("/method/groups.getById")
                                                .queryParam("access_token", accessToken)
                                                .queryParam("group_id", externalId.replace("-", ""))
                                                .build();
                                    })
                                    .retrieve()
                                    .body(JsonNode.class);
                    yield body != null && !body.has("error");
                }
                case "tg" -> checkTelegram(accessToken, externalId).ok();
                case "ok" -> {
                    JsonNode body = socialClient
                            .get()
                            .uri(uriBuilder -> uriBuilder
                                    .path("/ok/fb.do")
                                    .queryParam("method", "group.getInfo")
                                    .queryParam("access_token", accessToken)
                                    .queryParam("gids", externalId)
                                    .build())
                            .retrieve()
                            .body(JsonNode.class);
                    yield body != null && !body.has("error_code");
                }
                case "max" -> checkMax(accessToken, externalId).ok();
                default -> false;
            };
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("Permission probe failed for {}: {}", network, SecretRedactor.redact(ex.toString()));
            return false;
        }
    }

    public String buildVkAuthorizeUrl(String state, String codeChallenge, String redirectUri) {
        String scopes = properties.vkScopes();
        if (properties.vkIdMode()) {
            log.info("vk.oauth.authorize requestedScopes={}", scopes);
        }
        return properties.vkAuthorizationUri()
                + "?response_type=code"
                + "&client_id="
                + enc(properties.vkClientId())
                + "&redirect_uri="
                + enc(redirectUri)
                + "&state="
                + enc(state)
                + "&code_challenge="
                + enc(codeChallenge)
                + "&code_challenge_method=S256"
                + "&scope="
                + enc(scopes)
                + (properties.vkIdMode() ? "&prompt=consent" : "");
    }

    public String buildOkAuthorizeUrl(String state, String redirectUri) {
        return properties.okAuthorizationUri()
                + "?response_type=code"
                + "&client_id="
                + enc(properties.okClientId())
                + "&redirect_uri="
                + enc(redirectUri)
                + "&state="
                + enc(state)
                + "&scope="
                + enc("VALUABLE_ACCESS;LONG_ACCESS_TOKEN;GROUP_CONTENT");
    }

    private Map<String, String> vkGroupsPageParams(String accessToken, int offset) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("access_token", accessToken);
        params.put("v", properties.vkApiVersion());
        params.put("extended", "1");
        params.put("filter", VK_GROUPS_MANAGED_FILTER);
        params.put("count", Integer.toString(VK_GROUPS_PAGE_SIZE));
        params.put("offset", Integer.toString(offset));
        return params;
    }

    private JsonNode vkApiForm(String path, Map<String, String> fields) {
        return vkApiClient
                .post()
                .uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form(fields))
                .retrieve()
                .body(JsonNode.class);
    }

    private JsonNode postForm(String provider, String uri, Map<String, String> fields) {
        try {
            JsonNode body = socialClient
                    .post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form(fields))
                    .retrieve()
                    .body(JsonNode.class);
            if (body != null && (body.has("error") || body.has("error_code"))) {
                log.warn("OAuth {} request failed: error={}", provider, safeOauthError(body));
                throw new IllegalStateException("OAuth token exchange failed for " + provider);
            }
            return body;
        } catch (RestClientResponseException ex) {
            boolean structured = structuredOauthError(ex.getResponseBodyAsString());
            log.warn(
                    "OAuth {} HTTP {} {}",
                    provider,
                    ex.getStatusCode().value(),
                    structured ? "rejected" : "without a provider error");
            if (structured) {
                throw new IllegalStateException("OAuth token exchange rejected for " + provider);
            }
            throw new IllegalStateException(
                    "OAuth token exchange failed for " + provider + " without a provider error");
        }
    }

    private static boolean structuredOauthError(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("{") && (trimmed.contains("\"error\"") || trimmed.contains("\"error_code\""));
    }

    private static String safeOauthError(JsonNode body) {
        String code = text(body, "error");
        if (code == null && body.has("error") && body.get("error").isObject()) {
            code = text(body.get("error"), "error_code");
        }
        return SecretRedactor.redact(code == null ? "unknown" : code);
    }

    private static boolean isVkProfile(String externalId) {
        return externalId != null && !externalId.isBlank() && !externalId.startsWith("-");
    }

    private String resolveTokenUri() {
        String uri = properties.vkTokenUri();
        if (uri.startsWith("http")) {
            return uri;
        }
        return trimSlash(properties.socialBaseUrl()) + uri;
    }

    private void validateReturnedState(JsonNode body, String expectedState) {
        if (body == null || expectedState == null || expectedState.isBlank()) {
            return;
        }
        String returned = text(body, "state");
        if (returned != null && !returned.equals(expectedState)) {
            throw new IllegalStateException("OAuth state mismatch for vk");
        }
    }

    private static String permissionFailure(JsonNode body) {
        if (body == null) {
            return "empty";
        }
        if (body.has("error") && body.get("error").isObject()) {
            int code = body.get("error").path("error_code").asInt(0);
            return code == 0 ? "error" : "error_code=" + code;
        }
        String code = text(body, "error");
        return code == null ? "no_mask" : SecretRedactor.redact(code);
    }

    private String fetchVkUserDisplayName(String accessToken, String rateLimitKey) {
        try {
            acquireVk(rateLimitKey, "users.get");
            JsonNode body = vkApiForm(
                    "/method/users.get",
                    Map.of("access_token", accessToken, "v", properties.vkApiVersion(), "fields", "photo_100"));
            if (body == null || body.has("error")) {
                return null;
            }
            JsonNode user =
                    body.path("response").isArray() && body.path("response").size() > 0
                            ? body.path("response").get(0)
                            : null;
            if (user == null) {
                return null;
            }
            String first = text(user, "first_name");
            String last = text(user, "last_name");
            if (first == null && last == null) {
                return null;
            }
            if (first == null) {
                return last;
            }
            if (last == null) {
                return first;
            }
            return first + " " + last;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String fetchVkUserId(String accessToken, String rateLimitKey) {
        try {
            acquireVk(rateLimitKey, "users.get");
            JsonNode body =
                    vkApiForm("/method/users.get", Map.of("access_token", accessToken, "v", properties.vkApiVersion()));
            if (body == null || body.has("error") || !body.path("response").isArray()) {
                return null;
            }
            JsonNode user =
                    body.path("response").size() > 0 ? body.path("response").get(0) : null;
            return user == null ? null : user.path("id").asText(null);
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void acquireVk(String rateLimitKey, String method) {
        ChannelContext ctx = vkThrottleContext(rateLimitKey);
        try {
            vkThrottle.beforeMethod(ctx, method);
        } catch (SocialApiException ex) {
            if (ex.errorClass() != ErrorClass.RATE_LIMITED) {
                throw ex;
            }
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ProblemCodes.RATE_LIMITED,
                    "Слишком много запросов к VK. Повторите через несколько секунд.");
        }
    }

    private static ChannelContext vkThrottleContext(String rateLimitKey) {
        if (rateLimitKey == null || rateLimitKey.isBlank()) {
            return new ChannelContext(null, null, null, null, Network.VK);
        }
        try {
            UUID accountId = UUID.fromString(rateLimitKey);
            return new ChannelContext(
                    null, null, null, null, Network.VK, null, null, null, accountId, java.util.Set.of());
        } catch (IllegalArgumentException ex) {
            return new ChannelContext(null, null, rateLimitKey, null, Network.VK);
        }
    }

    static String vkUserKey(String externalUserId) {
        if (externalUserId == null || externalUserId.isBlank()) {
            return null;
        }
        return "vk-user:" + externalUserId;
    }

    private OAuthToken parseOAuth(JsonNode body, String network) {
        if (body == null || body.has("error") || body.has("error_code")) {
            throw new IllegalStateException("OAuth token exchange failed for " + network);
        }
        String access = text(body, "access_token");
        String refresh = text(body, "refresh_token");
        long expiresIn = body.path("expires_in").asLong(3600);
        String userId = firstText(body, "user_id", "uid", "x_mail_ru_vid");
        if (userId == null) {
            userId = firstText(body.path("user"), "user_id", "id");
        }
        String name = firstText(body, "name", "display_name");
        if (name == null) {
            name = network + "-user-" + userId;
        }
        return new OAuthToken(access, refresh, Instant.now().plusSeconds(expiresIn), userId, name, parseScopes(body));
    }

    static String[] parseScopes(JsonNode body) {
        if (body == null || !body.has("scope") || body.get("scope").isNull()) {
            return null;
        }
        JsonNode scope = body.get("scope");
        if (scope.isArray()) {
            List<String> values = new ArrayList<>();
            scope.forEach(item -> {
                String text = item.asText("").trim();
                if (!text.isEmpty()) {
                    values.add(text);
                }
            });
            return values.toArray(String[]::new);
        }
        if (scope.isNumber()) {
            return new String[] {scope.asText()};
        }
        String raw = scope.asText("").trim();
        if (raw.isEmpty()) {
            return new String[0];
        }
        return Arrays.stream(raw.split("[,\\s]+"))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .toArray(String[]::new);
    }

    private List<RemoteChannel> parseVkGroups(JsonNode body) {
        List<RemoteChannel> result = new ArrayList<>();
        if (body == null || body.has("error")) {
            return result;
        }
        JsonNode items = body.path("response").path("items");
        if (!items.isArray()) {
            return result;
        }
        for (JsonNode item : items) {
            // groups.get is already filtered to managed communities. Missing flags still count:
            // editor/moder rows sometimes omit is_admin, and dropping them hid groups after sync.
            boolean admin = (!item.has("is_admin") && !item.has("admin_level"))
                    || item.path("is_admin").asInt(0) == 1
                    || item.path("admin_level").asInt(0) > 0;
            String id = item.path("id").asText();
            String avatar = firstText(item, "photo_100", "photo_50");
            result.add(new RemoteChannel(
                    "-" + id,
                    "group",
                    text(item, "name"),
                    avatar,
                    text(item, "screen_name"),
                    admin,
                    text(item, "access_token")));
        }
        JsonNode profile = body.path("response").path("profile");
        if (!profile.isMissingNode() && !profile.isNull()) {
            result.add(new RemoteChannel(
                    profile.path("id").asText(),
                    "profile",
                    text(profile, "first_name") + " " + text(profile, "last_name"),
                    firstText(profile, "photo_100", "photo_50"),
                    null,
                    true,
                    null));
        }
        return result;
    }

    private List<RemoteChannel> parseOkGroups(JsonNode body) {
        List<RemoteChannel> result = new ArrayList<>();
        if (body == null) {
            return result;
        }
        JsonNode groups = body.isArray() ? body : body.path("groups");
        if (!groups.isArray()) {
            return result;
        }
        for (JsonNode item : groups) {
            boolean admin = item.path("role").asText("").equalsIgnoreCase("ADMIN")
                    || item.path("is_admin").asBoolean(false);
            result.add(new RemoteChannel(
                    item.path("uid").asText(item.path("id").asText()),
                    "group",
                    text(item, "name"),
                    text(item, "pic_avatar"),
                    null,
                    admin,
                    null));
        }
        return result;
    }

    private static String mapTgType(String type) {
        if (type == null) {
            return "channel";
        }
        return switch (type) {
            case "group", "supergroup" -> "chat";
            case "channel" -> "channel";
            default -> "channel";
        };
    }

    private static String mapMaxType(String type) {
        if (type == null) {
            return "channel";
        }
        return type.equalsIgnoreCase("channel") ? "channel" : "chat";
    }

    private static String form(Map<String, String> fields) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue() == null ? "" : e.getValue()));
        }
        return sb.toString();
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String firstText(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            String value = text(node, field);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String trimSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://127.0.0.1:8090";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
