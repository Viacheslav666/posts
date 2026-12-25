package ru.posts.api.bots;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkBotConfigEntity;
import ru.posts.persistence.entity.VkBotEventLogEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkBotConfigRepository;
import ru.posts.persistence.repository.VkBotEventLogRepository;

/** VK Callback API entry: confirmation, secret check, event_id dedup, dispatch to enabled bots. */
@Service
@Profile("!openapi")
public class VkBotCallbackService {

    private static final Logger log = LoggerFactory.getLogger(VkBotCallbackService.class);

    private final ChannelRepository channelRepository;
    private final VkBotConfigRepository configRepository;
    private final VkBotEventLogRepository eventLogRepository;
    private final VkBotDispatcher dispatcher;

    public VkBotCallbackService(
            ChannelRepository channelRepository,
            VkBotConfigRepository configRepository,
            VkBotEventLogRepository eventLogRepository,
            VkBotDispatcher dispatcher) {
        this.channelRepository = channelRepository;
        this.configRepository = configRepository;
        this.eventLogRepository = eventLogRepository;
        this.dispatcher = dispatcher;
    }

    @Transactional
    public String handle(UUID channelId, JsonNode body) {
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        List<VkBotConfigEntity> configs = configRepository.findByChannelId(channelId);
        if (configs.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Bot callback is not configured");
        }
        String type = body.path("type").asText("");
        VkBotConfigEntity any = configs.get(0);
        if ("confirmation".equals(type)) {
            String code = firstNonBlank(configs, VkBotConfigEntity::getConfirmationCode);
            if (code == null || code.isBlank()) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Confirmation code not ready");
            }
            return code;
        }
        String provided = body.path("secret").asText(null);
        String expected = firstNonBlank(configs, VkBotConfigEntity::getCallbackSecret);
        if (!constantTimeEquals(expected, provided)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ProblemCodes.UNAUTHORIZED, "Invalid VK callback secret");
        }
        String groupId = body.path("group_id").asText(null);
        if (groupId != null && channel.getExternalId() != null) {
            String expectedGroup = channel.getExternalId().startsWith("-")
                    ? channel.getExternalId().substring(1)
                    : channel.getExternalId();
            if (!expectedGroup.equals(groupId) && !channel.getExternalId().equals(groupId)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED, ProblemCodes.UNAUTHORIZED, "group_id mismatch");
            }
        }
        String eventId = body.path("event_id").asText(null);
        if (eventId != null && !eventId.isBlank()) {
            if (eventLogRepository
                    .findFirstByChannelIdAndEventId(channelId, eventId)
                    .isPresent()) {
                writeLog(channel, null, eventId, type, null, "duplicate", "Повторная доставка события");
                return "ok";
            }
            try {
                writeLog(channel, null, eventId, type, null, "processed", "accepted");
            } catch (DataIntegrityViolationException ex) {
                return "ok";
            }
        }
        List<VkBotConfigEntity> enabled =
                configs.stream().filter(VkBotConfigEntity::isEnabled).toList();
        for (VkBotConfigEntity config : enabled) {
            try {
                dispatcher.dispatch(channel, config, type, body);
                config.setLastEventAt(Instant.now());
                config.setLastError(null);
                config.setUpdatedAt(Instant.now());
                configRepository.save(config);
                writeLog(channel, config, eventId, type, config.getBotType(), "processed", "ok");
            } catch (RuntimeException ex) {
                log.warn("VK bot handler failed type={} bot={}: {}", type, config.getBotType(), ex.toString());
                config.setLastEventAt(Instant.now());
                config.setLastError(trimError(ex.getMessage()));
                config.setUpdatedAt(Instant.now());
                configRepository.save(config);
                writeLog(channel, config, eventId, type, config.getBotType(), "error", trimError(ex.getMessage()));
            }
        }
        if (enabled.isEmpty()) {
            writeLog(channel, any, eventId, type, null, "skipped", "Нет включённых ботов");
        }
        return "ok";
    }

    private void writeLog(
            ChannelEntity channel,
            VkBotConfigEntity config,
            String eventId,
            String eventType,
            String botType,
            String status,
            String message) {
        VkBotEventLogEntity row = new VkBotEventLogEntity();
        row.setWorkspaceId(channel.getWorkspaceId());
        row.setChannelId(channel.getId());
        row.setConfigId(config == null ? null : config.getId());
        row.setEventId(botType == null ? eventId : null);
        if (botType != null) {
            row.setEventId(null);
        }
        row.setEventType(eventType == null ? "" : eventType);
        row.setBotType(botType);
        row.setStatus(status);
        row.setMessage(message);
        row.setCreatedAt(Instant.now());
        eventLogRepository.save(row);
    }

    static boolean constantTimeEquals(String expected, String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = provided.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private static String firstNonBlank(
            List<VkBotConfigEntity> configs, java.util.function.Function<VkBotConfigEntity, String> getter) {
        for (VkBotConfigEntity config : configs) {
            String value = getter.apply(config);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String trimError(String message) {
        if (message == null) {
            return "error";
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
