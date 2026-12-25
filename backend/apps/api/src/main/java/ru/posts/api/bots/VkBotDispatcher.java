package ru.posts.api.bots;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkBotAnonSessionEntity;
import ru.posts.persistence.entity.VkBotConfigEntity;
import ru.posts.persistence.repository.VkBotAnonSessionRepository;

/** Dispatches a Callback API event to one enabled bot config. */
@Service
@Profile("!openapi")
public class VkBotDispatcher {

    private final VkBotApiClient vk;
    private final VkBotExternalClients external;
    private final WorkspaceTokenVault tokenVault;
    private final ApiTokenResolver tokenResolver;
    private final VkBotAnonSessionRepository anonSessions;

    public VkBotDispatcher(
            VkBotApiClient vk,
            VkBotExternalClients external,
            WorkspaceTokenVault tokenVault,
            ApiTokenResolver tokenResolver,
            VkBotAnonSessionRepository anonSessions) {
        this.vk = vk;
        this.external = external;
        this.tokenVault = tokenVault;
        this.tokenResolver = tokenResolver;
        this.anonSessions = anonSessions;
    }

    public void dispatch(ChannelEntity channel, VkBotConfigEntity config, String type, JsonNode body) {
        String token = resolveToken(channel, config);
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("Нет токена сообщества");
        }
        JsonNode object = body.path("object");
        switch (config.getBotType()) {
            case VkBotTypes.FIRST_COMMENT -> handleFirstComment(channel, config, type, object, token);
            case VkBotTypes.VK_STORIES -> handleStories(channel, type, object, token);
            case VkBotTypes.AI_ASSISTANT -> handleAi(channel, config, type, object, token);
            case VkBotTypes.COMMENTATOR -> handleCommentator(channel, config, type, object, token);
            case VkBotTypes.CHATBOT -> handleChatbot(config, type, object, token);
            case VkBotTypes.ANON_CHAT -> handleAnon(channel, config, type, object, token);
            case VkBotTypes.WIKIPEDIA -> handleWikipedia(type, object, token);
            case VkBotTypes.WEATHER -> handleWeather(config, type, object, token);
            case VkBotTypes.VOICE -> handleVoice(config, type, object, token);
            case VkBotTypes.FACT -> handleFact(type, object, token);
            case VkBotTypes.MEME -> handleMeme(config, type, object, token);
            default -> {
                // unknown types are ignored
            }
        }
    }

    private void handleFirstComment(
            ChannelEntity channel, VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"wall_post_new".equals(type)) {
            return;
        }
        long postId = object.path("id").asLong(0);
        if (postId <= 0) {
            return;
        }
        String text = VkBotExternalClients.string(config.getConfigJson(), "text", "Спасибо, что вы с нами!");
        vk.call(
                "wall.createComment",
                Map.of(
                        "owner_id",
                        ownerId(channel),
                        "post_id",
                        Long.toString(postId),
                        "from_group",
                        "1",
                        "message",
                        text,
                        "guid",
                        UUID.randomUUID().toString()),
                token);
    }

    private void handleStories(ChannelEntity channel, String type, JsonNode object, String token) {
        if (!"wall_post_new".equals(type)) {
            return;
        }
        String photoUrl = firstPhotoUrl(object);
        if (photoUrl == null) {
            throw new IllegalStateException("Для истории нужна фотография в посте");
        }
        JsonNode server = vk.call(
                "stories.getPhotoUploadServer", Map.of("add_to_news", "1", "group_id", groupId(channel)), token);
        String uploadUrl = server.path("upload_url").asText(null);
        if (uploadUrl == null || uploadUrl.isBlank()) {
            throw new IllegalStateException("VK не вернул upload_url для истории");
        }
        byte[] photo = vk.download(photoUrl);
        if (photo == null || photo.length == 0) {
            throw new IllegalStateException("Не удалось скачать фото поста");
        }
        JsonNode uploaded = vk.uploadMultipart(uploadUrl, "file", "story.jpg", photo);
        String uploadResult = uploaded.path("response")
                .path("upload_result")
                .asText(uploaded.path("upload_result").asText(""));
        if (uploadResult.isBlank()) {
            throw new IllegalStateException("VK не вернул upload_result для истории");
        }
        vk.call("stories.save", Map.of("upload_results", uploadResult), token);
    }

    private void handleAi(ChannelEntity channel, VkBotConfigEntity config, String type, JsonNode object, String token) {
        Map<String, Object> cfg = config.getConfigJson();
        boolean comments = bool(cfg, "replyInComments", true);
        boolean messages = bool(cfg, "replyInMessages", true);
        String userKey = decryptUserKey(channel, cfg);
        if ("message_new".equals(type) && messages) {
            JsonNode message = messageNode(object);
            if (fromBot(message)) {
                return;
            }
            String text = message.path("text").asText("");
            if (text.isBlank()) {
                return;
            }
            String reply = external.aiReply(cfg, text, userKey);
            sendMessage(message.path("peer_id").asLong(message.path("from_id").asLong()), reply, null, token);
            return;
        }
        if ("wall_reply_new".equals(type) && comments) {
            if (object.path("from_id").asLong(0) < 0) {
                return;
            }
            String text = object.path("text").asText("");
            if (text.isBlank()) {
                return;
            }
            String reply = external.aiReply(cfg, text, userKey);
            vk.call(
                    "wall.createComment",
                    Map.of(
                            "owner_id",
                            ownerId(channel),
                            "post_id",
                            object.path("post_id").asText(),
                            "reply_to_comment",
                            object.path("id").asText(),
                            "from_group",
                            "1",
                            "message",
                            reply),
                    token);
        }
    }

    private void handleCommentator(
            ChannelEntity channel, VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"wall_reply_new".equals(type)) {
            return;
        }
        if (object.path("from_id").asLong(0) < 0) {
            return;
        }
        String text = object.path("text").asText("");
        String reply = matchRule(config.getConfigJson(), text);
        if (reply == null) {
            return;
        }
        vk.call(
                "wall.createComment",
                Map.of(
                        "owner_id",
                        ownerId(channel),
                        "post_id",
                        object.path("post_id").asText(),
                        "reply_to_comment",
                        object.path("id").asText(),
                        "from_group",
                        "1",
                        "message",
                        reply),
                token);
    }

    private void handleChatbot(VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        if (fromBot(message)) {
            return;
        }
        String text = message.path("text").asText("");
        String reply = matchCommand(config.getConfigJson(), text);
        String keyboard = keyboardJson(config.getConfigJson());
        if (reply == null && isHelp(text)) {
            reply = "Доступные команды настроены в чат-боте сообщества.";
        }
        if (reply == null) {
            return;
        }
        sendMessage(peerId(message), reply, keyboard, token);
    }

    private void handleAnon(
            ChannelEntity channel, VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        if (fromBot(message)) {
            return;
        }
        long userId = message.path("from_id").asLong();
        long peer = peerId(message);
        String text = message.path("text").asText("");
        VkBotAnonSessionEntity session = anonSessions
                .findByChannelIdAndUserId(channel.getId(), userId)
                .orElseGet(() -> newSession(channel, config, userId));

        if (VkBotCommands.isAnonStopKeyboard(text)) {
            session.setKeyboardHidden(true);
            session.setUpdatedAt(Instant.now());
            anonSessions.save(session);
            sendMessage(
                    peer,
                    "Клавиатура скрыта. Напишите Начать, чтобы вернуть кнопки.",
                    "{\"buttons\":[],\"one_time\":true}",
                    token);
            return;
        }
        Optional<String> gender = VkBotCommands.genderChoice(text);
        if (gender.isPresent()) {
            session.setGender(gender.get());
            session.setUpdatedAt(Instant.now());
            anonSessions.save(session);
            sendMessage(peer, "Пол сохранён. Теперь выберите, кого искать.", anonKeyboard(session), token);
            return;
        }
        Optional<String> preferred = VkBotCommands.preferredGenderChoice(text);
        if (preferred.isPresent()) {
            session.setPreferredGender(preferred.get());
            session.setUpdatedAt(Instant.now());
            anonSessions.save(session);
            sendMessage(peer, "Предпочтение сохранено. Нажмите Начать.", anonKeyboard(session), token);
            return;
        }
        if (VkBotCommands.isAnonStopChat(text)) {
            endSession(session, token);
            sendMessage(
                    peer,
                    "Диалог завершён. Нажмите Начать, чтобы найти нового собеседника.",
                    anonKeyboard(session),
                    token);
            return;
        }
        if (VkBotCommands.isAnonStart(text)
                || "idle".equals(session.getStatus())
                || "ended".equals(session.getStatus())) {
            if (!VkBotCommands.isAnonStart(text)
                    && ("idle".equals(session.getStatus()) || "ended".equals(session.getStatus()))) {
                sendMessage(peer, "Анонимный чат. Выберите пол и нажмите Начать.", anonKeyboard(session), token);
                session.setStatus("idle");
                session.setUpdatedAt(Instant.now());
                anonSessions.save(session);
                return;
            }
            session.setStatus("queued");
            session.setPeerUserId(null);
            session.setKeyboardHidden(false);
            session.setUpdatedAt(Instant.now());
            anonSessions.save(session);
            List<VkBotAnonSessionEntity> queue =
                    anonSessions.findByChannelIdAndStatusOrderByCreatedAtAsc(channel.getId(), "queued");
            Optional<VkBotAnonSessionEntity> partner = VkBotAnonMatcher.findPartner(session, queue);
            if (partner.isPresent()) {
                VkBotAnonSessionEntity other = partner.get();
                session.setStatus("active");
                session.setPeerUserId(other.getUserId());
                other.setStatus("active");
                other.setPeerUserId(session.getUserId());
                session.setUpdatedAt(Instant.now());
                other.setUpdatedAt(Instant.now());
                anonSessions.save(session);
                anonSessions.save(other);
                sendMessage(
                        peer,
                        "Собеседник найден. Пишите сообщение, Стоп завершает диалог.",
                        anonKeyboard(session),
                        token);
                sendMessage(
                        other.getUserId(),
                        "Собеседник найден. Пишите сообщение, Стоп завершает диалог.",
                        anonKeyboard(other),
                        token);
            } else {
                sendMessage(
                        peer,
                        "Ищем собеседника. Как только кто-то подойдёт, чат начнётся.",
                        anonKeyboard(session),
                        token);
            }
            return;
        }
        if ("active".equals(session.getStatus()) && session.getPeerUserId() != null) {
            sendMessage(
                    session.getPeerUserId(),
                    text,
                    anonKeyboard(peerSession(channel.getId(), session.getPeerUserId())),
                    token);
            return;
        }
        sendMessage(peer, "Нажмите Начать, чтобы войти в анонимный чат.", anonKeyboard(session), token);
        anonSessions.save(session);
    }

    private void handleWikipedia(String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        Optional<String> query = VkBotCommands.wikiQuery(message.path("text").asText(""));
        if (query.isEmpty()) {
            return;
        }
        sendMessage(peerId(message), external.wikipediaSummary(query.get()), null, token);
    }

    private void handleWeather(VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        Optional<String> city = VkBotCommands.weatherCity(message.path("text").asText(""));
        if (city.isEmpty()) {
            return;
        }
        String defaultCity = VkBotExternalClients.string(config.getConfigJson(), "defaultCity", "Москва");
        String keyboard =
                "{\"one_time\":false,\"buttons\":[[{\"action\":{\"type\":\"text\",\"label\":\"Погода\"},\"color\":\"primary\"}]]}";
        sendMessage(peerId(message), external.weather(city.get(), defaultCity), keyboard, token);
    }

    private void handleVoice(VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        String text = message.path("text").asText("");
        if (text.isBlank() || text.startsWith("/")) {
            return;
        }
        String provider = VkBotExternalClients.string(config.getConfigJson(), "ttsProvider", "free");
        byte[] audio = external.synthesize(text, provider);
        if (audio.length == 0) {
            sendMessage(peerId(message), "Не удалось синтезировать голос. Проверьте настройки TTS.", null, token);
            return;
        }
        try {
            JsonNode server = vk.call(
                    "docs.getMessagesUploadServer",
                    Map.of("type", "audio_message", "peer_id", Long.toString(peerId(message))),
                    token);
            String uploadUrl = server.path("upload_url").asText("");
            if (uploadUrl.isBlank()) {
                throw new IllegalStateException("no upload_url");
            }
            JsonNode uploaded = vk.uploadMultipart(uploadUrl, "file", "voice.ogg", audio);
            String file = uploaded.path("file").asText("");
            if (file.isBlank()) {
                throw new IllegalStateException("empty voice upload");
            }
            JsonNode saved = vk.call("docs.save", Map.of("file", file), token);
            JsonNode audioMessage = saved.path("audio_message");
            String attachment = "doc"
                    + audioMessage.path("owner_id").asText()
                    + "_"
                    + audioMessage.path("id").asText();
            vk.call(
                    "messages.send",
                    Map.of(
                            "peer_id",
                            Long.toString(peerId(message)),
                            "random_id",
                            Integer.toString(ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)),
                            "attachment",
                            attachment),
                    token);
        } catch (RuntimeException ex) {
            sendMessage(peerId(message), "Не удалось загрузить голосовое сообщение.", null, token);
        }
    }

    private void handleFact(String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        if (!VkBotCommands.isFact(message.path("text").asText(""))) {
            return;
        }
        String keyboard =
                "{\"one_time\":false,\"buttons\":[[{\"action\":{\"type\":\"text\",\"label\":\"Факт\"},\"color\":\"primary\"}]]}";
        sendMessage(peerId(message), VkBotFacts.randomFact(), keyboard, token);
    }

    private void handleMeme(VkBotConfigEntity config, String type, JsonNode object, String token) {
        if (!"message_new".equals(type)) {
            return;
        }
        JsonNode message = messageNode(object);
        if (!VkBotCommands.isMeme(message.path("text").asText(""))) {
            return;
        }
        List<String> donors = donorIds(config.getConfigJson());
        if (donors.isEmpty()) {
            sendMessage(peerId(message), "Добавьте сообщества-доноры в настройках мем-бота.", memeKeyboard(), token);
            return;
        }
        String donor = donors.get(ThreadLocalRandom.current().nextInt(donors.size()));
        String owner = donor.startsWith("-") ? donor : "-" + donor;
        JsonNode wall = vk.call("wall.get", Map.of("owner_id", owner, "count", "20", "filter", "owner"), token);
        JsonNode items = wall.path("items");
        List<JsonNode> withPhoto = new ArrayList<>();
        if (items.isArray()) {
            for (JsonNode item : items) {
                if (firstPhotoUrl(item) != null) {
                    withPhoto.add(item);
                }
            }
        }
        if (withPhoto.isEmpty()) {
            sendMessage(peerId(message), "В выбранных сообществах пока нет мемов с картинкой.", memeKeyboard(), token);
            return;
        }
        JsonNode pick = withPhoto.get(ThreadLocalRandom.current().nextInt(withPhoto.size()));
        String attachment = "wall" + pick.path("owner_id").asText(owner) + "_"
                + pick.path("id").asText();
        vk.call(
                "messages.send",
                Map.of(
                        "peer_id",
                        Long.toString(peerId(message)),
                        "random_id",
                        Integer.toString(ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)),
                        "message",
                        pick.path("text").asText("Мем"),
                        "attachment",
                        attachment,
                        "keyboard",
                        memeKeyboard()),
                token);
    }

    private void sendMessage(long peerId, String text, String keyboard, String token) {
        java.util.LinkedHashMap<String, String> params = new java.util.LinkedHashMap<>();
        params.put("peer_id", Long.toString(peerId));
        params.put("random_id", Integer.toString(ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)));
        params.put("message", text == null ? "" : text);
        if (keyboard != null) {
            params.put("keyboard", keyboard);
        }
        vk.call("messages.send", params, token);
    }

    private String resolveToken(ChannelEntity channel, VkBotConfigEntity config) {
        if (config.getCommunityTokenEncrypted() != null) {
            String unsealed = tokenVault.unseal(channel.getWorkspaceId(), config.getCommunityTokenEncrypted());
            if (unsealed != null && !unsealed.isBlank()) {
                return unsealed;
            }
        }
        return tokenResolver.groupToken(channel);
    }

    private String decryptUserKey(ChannelEntity channel, Map<String, Object> cfg) {
        Object enc = cfg.get("apiKeyEncrypted");
        if (enc instanceof String hex && !hex.isBlank()) {
            try {
                return tokenVault.unseal(
                        channel.getWorkspaceId(), java.util.HexFormat.of().parseHex(hex));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private VkBotAnonSessionEntity newSession(ChannelEntity channel, VkBotConfigEntity config, long userId) {
        VkBotAnonSessionEntity session = new VkBotAnonSessionEntity();
        session.setWorkspaceId(channel.getWorkspaceId());
        session.setChannelId(channel.getId());
        session.setConfigId(config.getId());
        session.setUserId(userId);
        session.setStatus("idle");
        session.setCreatedAt(Instant.now());
        session.setUpdatedAt(Instant.now());
        return session;
    }

    private void endSession(VkBotAnonSessionEntity session, String token) {
        Long peer = session.getPeerUserId();
        session.setStatus("ended");
        session.setPeerUserId(null);
        session.setUpdatedAt(Instant.now());
        anonSessions.save(session);
        if (peer != null) {
            anonSessions.findByChannelIdAndUserId(session.getChannelId(), peer).ifPresent(other -> {
                other.setStatus("ended");
                other.setPeerUserId(null);
                other.setUpdatedAt(Instant.now());
                anonSessions.save(other);
                sendMessage(peer, "Собеседник завершил диалог.", anonKeyboard(other), token);
            });
        }
    }

    private VkBotAnonSessionEntity peerSession(UUID channelId, long userId) {
        return anonSessions.findByChannelIdAndUserId(channelId, userId).orElseGet(VkBotAnonSessionEntity::new);
    }

    static String matchRule(Map<String, Object> config, String text) {
        Object rules = config == null ? null : config.get("rules");
        if (!(rules instanceof List<?> list)) {
            return null;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                String keyword = String.valueOf(map.get("keyword") == null ? "" : map.get("keyword"));
                String reply = String.valueOf(map.get("reply") == null ? "" : map.get("reply"));
                if (VkBotKeywordMatcher.containsKeyword(text, keyword) && !reply.isBlank()) {
                    return reply;
                }
            }
        }
        return null;
    }

    static String matchCommand(Map<String, Object> config, String text) {
        Object commands = config == null ? null : config.get("commands");
        if (!(commands instanceof List<?> list)) {
            return null;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                String command = String.valueOf(map.get("command") == null ? "" : map.get("command"));
                String reply = String.valueOf(map.get("reply") == null ? "" : map.get("reply"));
                if (VkBotKeywordMatcher.equalsCommand(text, command) && !reply.isBlank()) {
                    return reply;
                }
            }
        }
        return null;
    }

    static String keyboardJson(Map<String, Object> config) {
        Object buttons = config == null ? null : config.get("buttons");
        if (!(buttons instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        StringBuilder json = new StringBuilder("{\"one_time\":false,\"buttons\":[");
        boolean first = true;
        for (Object button : list) {
            String label = String.valueOf(button);
            if (label.isBlank()) {
                continue;
            }
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append("[{\"action\":{\"type\":\"text\",\"label\":\"")
                    .append(label.replace("\"", ""))
                    .append("\"},\"color\":\"primary\"}]");
        }
        json.append("]}");
        return first ? null : json.toString();
    }

    private static String anonKeyboard(VkBotAnonSessionEntity session) {
        if (session != null && session.isKeyboardHidden()) {
            return "{\"buttons\":[],\"one_time\":true}";
        }
        return "{\"one_time\":false,\"buttons\":["
                + "[{\"action\":{\"type\":\"text\",\"label\":\"Я парень\"},\"color\":\"primary\"},"
                + "{\"action\":{\"type\":\"text\",\"label\":\"Я девушка\"},\"color\":\"primary\"}],"
                + "[{\"action\":{\"type\":\"text\",\"label\":\"Ищу парня\"}},"
                + "{\"action\":{\"type\":\"text\",\"label\":\"Ищу девушку\"}},"
                + "{\"action\":{\"type\":\"text\",\"label\":\"Любой пол\"}}],"
                + "[{\"action\":{\"type\":\"text\",\"label\":\"Начать\"},\"color\":\"positive\"},"
                + "{\"action\":{\"type\":\"text\",\"label\":\"Стоп\"},\"color\":\"negative\"}]"
                + "]}";
    }

    private static String memeKeyboard() {
        return "{\"one_time\":false,\"buttons\":[[{\"action\":{\"type\":\"text\",\"label\":\"Хочу мем\"},\"color\":\"primary\"}]]}";
    }

    private static List<String> donorIds(Map<String, Object> config) {
        Object raw = config == null ? null : config.get("donorGroupIds");
        List<String> ids = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    ids.add(String.valueOf(item).trim());
                }
            }
        } else if (raw instanceof String text && !text.isBlank()) {
            for (String part : text.split("[,\\s]+")) {
                if (!part.isBlank()) {
                    ids.add(part.trim());
                }
            }
        }
        return ids;
    }

    private static JsonNode messageNode(JsonNode object) {
        return object.has("message") ? object.path("message") : object;
    }

    private static long peerId(JsonNode message) {
        long peer = message.path("peer_id").asLong(0);
        return peer != 0 ? peer : message.path("from_id").asLong();
    }

    private static boolean fromBot(JsonNode message) {
        long from = message.path("from_id").asLong(0);
        if (from < 0) {
            return true;
        }
        return message.path("out").asInt(0) == 1;
    }

    private static String ownerId(ChannelEntity channel) {
        String external = channel.getExternalId() == null ? "0" : channel.getExternalId();
        return external.startsWith("-") ? external : "-" + external;
    }

    private static String groupId(ChannelEntity channel) {
        String external = channel.getExternalId() == null ? "0" : channel.getExternalId();
        return external.startsWith("-") ? external.substring(1) : external;
    }

    static String firstPhotoUrl(JsonNode object) {
        JsonNode attachments = object.path("attachments");
        if (!attachments.isArray()) {
            return null;
        }
        for (JsonNode attachment : attachments) {
            if (!"photo".equals(attachment.path("type").asText())) {
                continue;
            }
            JsonNode sizes = attachment.path("photo").path("sizes");
            String best = null;
            int bestWidth = -1;
            if (sizes.isArray()) {
                for (JsonNode size : sizes) {
                    int width = size.path("width").asInt(0);
                    if (width >= bestWidth) {
                        bestWidth = width;
                        best = size.path("url").asText(null);
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private static boolean bool(Map<String, Object> config, String key, boolean fallback) {
        if (config == null || !config.containsKey(key) || config.get(key) == null) {
            return fallback;
        }
        Object value = config.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private static boolean isHelp(String text) {
        String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        return n.equals("помощь") || n.equals("/help") || n.equals("help");
    }
}
