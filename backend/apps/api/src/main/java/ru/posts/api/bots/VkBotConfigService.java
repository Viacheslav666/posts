package ru.posts.api.bots;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.api.web.dto.bots.VkBotDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkBotConfigEntity;
import ru.posts.persistence.entity.VkBotEventLogEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkBotConfigRepository;
import ru.posts.persistence.repository.VkBotEventLogRepository;
import ru.posts.social.inbound.client.VkCallbackClient;

@Service
@Profile("!openapi")
@Transactional
public class VkBotConfigService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final WorkspaceAccessService access;
    private final VkBotConfigRepository configRepository;
    private final VkBotEventLogRepository eventLogRepository;
    private final ChannelRepository channelRepository;
    private final WorkspaceTokenVault tokenVault;
    private final ApiTokenResolver tokenResolver;
    private final VkCallbackClient vkCallbackClient;
    private final String publicBaseUrl;

    public VkBotConfigService(
            WorkspaceAccessService access,
            VkBotConfigRepository configRepository,
            VkBotEventLogRepository eventLogRepository,
            ChannelRepository channelRepository,
            WorkspaceTokenVault tokenVault,
            ApiTokenResolver tokenResolver,
            VkCallbackClient vkCallbackClient,
            @Value("${posts.public-base-url:http://127.0.0.1:8080}") String publicBaseUrl) {
        this.access = access;
        this.configRepository = configRepository;
        this.eventLogRepository = eventLogRepository;
        this.channelRepository = channelRepository;
        this.tokenVault = tokenVault;
        this.tokenResolver = tokenResolver;
        this.vkCallbackClient = vkCallbackClient;
        this.publicBaseUrl = publicBaseUrl;
    }

    @Transactional(readOnly = true)
    public VkBotDtos.VkBotTypeList types() {
        return new VkBotDtos.VkBotTypeList(VkBotTypes.catalog());
    }

    @Transactional(readOnly = true)
    public VkBotDtos.VkBotConfigList list(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        List<VkBotDtos.VkBotConfig> items = configRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(this::toDto)
                .toList();
        return new VkBotDtos.VkBotConfigList(items);
    }

    public VkBotDtos.VkBotConfig create(UUID userId, VkBotDtos.VkBotConfigCreate request) {
        access.requirePermission(request.workspaceId(), userId, "automations.manage");
        if (!VkBotTypes.isKnown(request.botType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Unknown bot type");
        }
        ChannelEntity channel = requireVkChannel(request.workspaceId(), request.channelId());
        configRepository
                .findByChannelIdAndBotType(channel.getId(), request.botType())
                .ifPresent(existing -> {
                    throw new ApiException(
                            HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Этот бот уже подключён к сообществу");
                });
        boolean enabled = request.enabled() == null || request.enabled();
        if (enabled) {
            requireExclusivePrimary(channel.getId(), request.botType(), null);
        }
        VkBotConfigEntity entity = new VkBotConfigEntity();
        entity.setWorkspaceId(request.workspaceId());
        entity.setChannelId(channel.getId());
        entity.setBotType(request.botType());
        entity.setEnabled(enabled);
        Map<String, Object> config = new LinkedHashMap<>(VkBotTypes.defaultConfig(request.botType()));
        if (request.config() != null) {
            config.putAll(sanitizeConfig(request.workspaceId(), request.config()));
        }
        entity.setConfigJson(normalizeConfig(request.botType(), config));
        if (request.communityToken() != null && !request.communityToken().isBlank()) {
            entity.setCommunityTokenEncrypted(tokenVault.seal(
                    request.workspaceId(), request.communityToken().trim()));
        }
        copyOrCreateCallback(entity, channel);
        entity.setCreatedAt(Instant.now());
        entity.setUpdatedAt(Instant.now());
        configRepository.save(entity);
        registerCallback(channel, entity);
        return toDto(entity);
    }

    public VkBotDtos.VkBotConfig patch(UUID userId, UUID id, VkBotDtos.VkBotConfigPatch request) {
        VkBotConfigEntity entity = requireConfig(userId, id, "automations.manage");
        boolean willBeEnabled = request.enabled() != null ? request.enabled() : entity.isEnabled();
        if (willBeEnabled) {
            requireExclusivePrimary(entity.getChannelId(), entity.getBotType(), entity.getId());
        }
        if (request.enabled() != null) {
            entity.setEnabled(request.enabled());
        }
        if (request.config() != null) {
            Map<String, Object> merged = new LinkedHashMap<>(entity.getConfigJson());
            merged.putAll(sanitizeConfig(entity.getWorkspaceId(), request.config()));
            entity.setConfigJson(normalizeConfig(entity.getBotType(), merged));
        }
        if (request.communityToken() != null && !request.communityToken().isBlank()) {
            entity.setCommunityTokenEncrypted(tokenVault.seal(
                    entity.getWorkspaceId(), request.communityToken().trim()));
        }
        entity.setUpdatedAt(Instant.now());
        configRepository.save(entity);
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(entity.getChannelId())
                .orElseThrow(WorkspaceAccessService::notFound);
        registerCallback(channel, entity);
        return toDto(entity);
    }

    public void delete(UUID userId, UUID id) {
        VkBotConfigEntity entity = requireConfig(userId, id, "automations.manage");
        configRepository.delete(entity);
    }

    @Transactional(readOnly = true)
    public VkBotDtos.VkBotEventLogList logs(UUID userId, UUID id) {
        VkBotConfigEntity entity = requireConfig(userId, id, "automations.view");
        List<VkBotEventLogEntity> rows =
                eventLogRepository.findByConfigIdOrderByCreatedAtDesc(entity.getId(), PageRequest.of(0, 50));
        if (rows.isEmpty()) {
            rows = eventLogRepository.findByChannelIdOrderByCreatedAtDesc(entity.getChannelId(), PageRequest.of(0, 50));
        }
        return new VkBotDtos.VkBotEventLogList(rows.stream().map(this::toLog).toList());
    }

    private void requireExclusivePrimary(UUID channelId, String botType, UUID currentId) {
        List<String> enabledTypes = configRepository.findByChannelIdAndEnabledTrue(channelId).stream()
                .filter(item -> currentId == null || !currentId.equals(item.getId()))
                .map(VkBotConfigEntity::getBotType)
                .toList();
        if (VkBotTypes.conflictsWithEnabledPrimary(botType, enabledTypes)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CONFLICT,
                    "В сообществе уже включён другой основной бот сообщений. Отключите его или выберите совмещаемый бот.");
        }
    }

    private VkBotConfigEntity requireConfig(UUID userId, UUID id, String permission) {
        VkBotConfigEntity entity = configRepository.findById(id).orElseThrow(WorkspaceAccessService::notFound);
        access.requirePermission(entity.getWorkspaceId(), userId, permission);
        return entity;
    }

    private ChannelEntity requireVkChannel(UUID workspaceId, UUID channelId) {
        ChannelEntity channel =
                channelRepository.findByIdAndDeletedAtIsNull(channelId).orElseThrow(WorkspaceAccessService::notFound);
        if (!workspaceId.equals(channel.getWorkspaceId())) {
            throw WorkspaceAccessService.notFound();
        }
        if (!"vk".equals(channel.getNetwork())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Нужен канал VK");
        }
        return channel;
    }

    private void copyOrCreateCallback(VkBotConfigEntity entity, ChannelEntity channel) {
        List<VkBotConfigEntity> siblings = configRepository.findByChannelId(channel.getId());
        for (VkBotConfigEntity sibling : siblings) {
            if (sibling.getCallbackSecret() != null && sibling.getConfirmationCode() != null) {
                entity.setCallbackSecret(sibling.getCallbackSecret());
                entity.setConfirmationCode(sibling.getConfirmationCode());
                return;
            }
        }
        entity.setCallbackSecret(randomSecret());
        try {
            String token = tokenResolver.groupToken(channel);
            String code = vkCallbackClient.getCallbackConfirmationCode(channel.getExternalId(), token);
            entity.setConfirmationCode(code);
        } catch (RuntimeException ex) {
            entity.setLastError("Не удалось получить код подтверждения Callback API");
        }
    }

    private void registerCallback(ChannelEntity channel, VkBotConfigEntity entity) {
        try {
            String token = entity.getCommunityTokenEncrypted() != null
                    ? tokenVault.unseal(channel.getWorkspaceId(), entity.getCommunityTokenEncrypted())
                    : tokenResolver.groupToken(channel);
            if (token == null || token.isBlank() || entity.getCallbackSecret() == null) {
                return;
            }
            if (entity.getConfirmationCode() == null
                    || entity.getConfirmationCode().isBlank()) {
                entity.setConfirmationCode(
                        vkCallbackClient.getCallbackConfirmationCode(channel.getExternalId(), token));
            }
            String url = trimSlash(publicBaseUrl) + "/api/v1/webhooks/vk-bots/" + channel.getId();
            List<VkCallbackClient.CallbackServer> servers =
                    vkCallbackClient.getCallbackServers(channel.getExternalId(), token);
            String serverId = servers.stream()
                    .filter(server -> url.equals(server.url()))
                    .map(VkCallbackClient.CallbackServer::id)
                    .findFirst()
                    .orElse(null);
            if (serverId == null) {
                serverId = vkCallbackClient.addCallbackServer(
                        channel.getExternalId(), url, "Posts bots", entity.getCallbackSecret(), token);
            }
            vkCallbackClient.setCallbackSettings(
                    channel.getExternalId(),
                    serverId,
                    Map.of("wall_post_new", "1", "wall_reply_new", "1", "message_new", "1"),
                    token);
            entity.setLastError(null);
            entity.setUpdatedAt(Instant.now());
            configRepository.save(entity);
            for (VkBotConfigEntity sibling : configRepository.findByChannelId(channel.getId())) {
                sibling.setCallbackSecret(entity.getCallbackSecret());
                sibling.setConfirmationCode(entity.getConfirmationCode());
                configRepository.save(sibling);
            }
        } catch (RuntimeException ex) {
            entity.setLastError("Callback API: " + (ex.getMessage() == null ? "ошибка регистрации" : ex.getMessage()));
            entity.setUpdatedAt(Instant.now());
            configRepository.save(entity);
        }
    }

    private Map<String, Object> sanitizeConfig(UUID workspaceId, Map<String, Object> incoming) {
        Map<String, Object> copy = new LinkedHashMap<>(incoming);
        Object apiKey = copy.remove("apiKey");
        if (apiKey instanceof String key && !key.isBlank()) {
            copy.put("apiKeyEncrypted", HexFormat.of().formatHex(tokenVault.seal(workspaceId, key.trim())));
            copy.put("hasApiKey", true);
        }
        copy.remove("communityToken");
        return copy;
    }

    private static Map<String, Object> normalizeConfig(String botType, Map<String, Object> config) {
        Map<String, Object> copy = new LinkedHashMap<>(config);
        if (!VkBotTypes.FIRST_COMMENT.equals(botType)) {
            copy.remove("text");
        }
        copy.remove("apiKey");
        copy.remove("communityToken");
        return copy;
    }

    private VkBotDtos.VkBotConfig toDto(VkBotConfigEntity entity) {
        ChannelEntity channel =
                channelRepository.findById(entity.getChannelId()).orElse(null);
        Map<String, Object> publicConfig = new LinkedHashMap<>(entity.getConfigJson());
        publicConfig.remove("apiKeyEncrypted");
        publicConfig.remove("apiKey");
        return new VkBotDtos.VkBotConfig(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getChannelId(),
                channel == null ? null : channel.getTitle(),
                entity.getBotType(),
                VkBotTypes.title(entity.getBotType()),
                entity.isEnabled(),
                publicConfig,
                entity.getCommunityTokenEncrypted() != null,
                entity.getConfirmationCode(),
                trimSlash(publicBaseUrl) + "/api/v1/webhooks/vk-bots/" + entity.getChannelId(),
                entity.getLastEventAt(),
                entity.getLastError(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }

    private VkBotDtos.VkBotEventLog toLog(VkBotEventLogEntity entity) {
        return new VkBotDtos.VkBotEventLog(
                entity.getId(),
                entity.getConfigId(),
                entity.getEventId(),
                entity.getEventType(),
                entity.getBotType(),
                entity.getStatus(),
                entity.getMessage(),
                entity.getCreatedAt());
    }

    private static String randomSecret() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String trimSlash(String value) {
        if (value == null || value.isBlank()) {
            return "http://127.0.0.1:8080";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
