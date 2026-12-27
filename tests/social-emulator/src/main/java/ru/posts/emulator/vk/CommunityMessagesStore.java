package ru.posts.emulator.vk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** In-memory VK community inbox used by messages.* emulator methods. */
@Component
public class CommunityMessagesStore {

    public static final String DEFAULT_TOKEN = "vk-community-messages";
    public static final long DEFAULT_GROUP_ID = 501L;

    public record Profile(long id, String firstName, String lastName, String photo) {}

    public record ChatMessage(long id, long peerId, long fromId, boolean outgoing, String text, long date) {}

    public record Conversation(long peerId, int unreadCount, long lastMessageId) {}

    private final ConcurrentHashMap<String, Community> communities = new ConcurrentHashMap<>();
    private final AtomicLong messageSeq = new AtomicLong(1000);

    public CommunityMessagesStore() {
        reset();
    }

    public synchronized void reset() {
        communities.clear();
        messageSeq.set(1000);
        Community community = new Community(DEFAULT_TOKEN, DEFAULT_GROUP_ID, "Сообщество Posts", "posts_community");
        community.profiles.put(42L, new Profile(42L, "Анна", "Иванова", "https://example.test/anna.png"));
        community.profiles.put(43L, new Profile(43L, "Иван", "Петров", "https://example.test/ivan.png"));
        long now = Instant.now().getEpochSecond();
        community.addIncoming(42L, "Здравствуйте, подскажите по заказу", now - 120, true);
        community.addIncoming(43L, "Спасибо, всё получила", now - 3600, false);
        communities.put(DEFAULT_TOKEN, community);
    }

    public Community findByToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        return communities.get(token);
    }

    public static String tokenForGroup(long groupId) {
        return groupId == DEFAULT_GROUP_ID ? DEFAULT_TOKEN : DEFAULT_TOKEN + "-" + groupId;
    }

    public synchronized Community ensureCommunity(long groupId) {
        String token = tokenForGroup(groupId);
        return communities.computeIfAbsent(
                token,
                key -> new Community(
                        key,
                        groupId,
                        groupId == DEFAULT_GROUP_ID ? "Сообщество Posts" : "Сообщество " + groupId,
                        groupId == DEFAULT_GROUP_ID ? "posts_community" : "community_" + groupId));
    }

    public synchronized Map<String, Object> conversations(Community community, String filter, int offset, int count) {
        List<Conversation> all = community.conversations();
        if ("unread".equals(filter)) {
            all = all.stream().filter(item -> item.unreadCount() > 0).toList();
        }
        int from = Math.min(Math.max(offset, 0), all.size());
        int to = Math.min(from + Math.max(count, 0), all.size());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Conversation conversation : all.subList(from, to)) {
            ChatMessage last = community.lastMessage(conversation.peerId());
            Map<String, Object> conv = new LinkedHashMap<>();
            conv.put("peer", Map.of("id", conversation.peerId(), "type", conversation.peerId() > 0 ? "user" : "group"));
            conv.put("unread_count", conversation.unreadCount());
            conv.put("last_message_id", conversation.lastMessageId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("conversation", conv);
            item.put("last_message", last == null ? Map.of() : community.toVk(last));
            items.add(item);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("count", all.size());
        response.put("unread_count", community.unreadTotal());
        response.put("items", items);
        response.put("profiles", community.profilePayload());
        response.put("groups", List.of());
        return response;
    }

    public synchronized Map<String, Object> history(Community community, long peerId, int offset, int count) {
        List<ChatMessage> all = community.history(peerId);
        int from = Math.min(Math.max(offset, 0), all.size());
        int to = Math.min(from + Math.max(count, 0), all.size());
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = all.size() - 1 - from; i >= all.size() - to; i--) {
            if (i >= 0 && i < all.size()) {
                items.add(community.toVk(all.get(i)));
            }
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("count", all.size());
        response.put("items", items);
        response.put("profiles", community.profilePayload());
        response.put("groups", List.of());
        return response;
    }

    public synchronized long send(Community community, long peerId, String text) {
        return community.addOutgoing(
                peerId, text == null ? "" : text, Instant.now().getEpochSecond(), messageSeq);
    }

    public synchronized void markAsRead(Community community, long peerId) {
        community.markAsRead(peerId);
    }

    public static final class Community {
        private final String token;
        private final long groupId;
        private final String title;
        private final String screenName;
        private final Map<Long, Profile> profiles = new LinkedHashMap<>();
        private final Map<Long, List<ChatMessage>> history = new LinkedHashMap<>();
        private final Map<Long, Integer> unread = new LinkedHashMap<>();

        Community(String token, long groupId, String title, String screenName) {
            this.token = token;
            this.groupId = groupId;
            this.title = title;
            this.screenName = screenName;
        }

        public String token() {
            return token;
        }

        public long groupId() {
            return groupId;
        }

        public String title() {
            return title;
        }

        public String screenName() {
            return screenName;
        }

        void addIncoming(long peerId, String text, long date, boolean unreadFlag) {
            long id = 100 + historyCount();
            history.computeIfAbsent(peerId, key -> new ArrayList<>())
                    .add(new ChatMessage(id, peerId, peerId, false, text, date));
            unread.put(peerId, unreadFlag ? 1 : 0);
        }

        long addOutgoing(long peerId, String text, long date, AtomicLong seq) {
            long id = seq.incrementAndGet();
            history.computeIfAbsent(peerId, key -> new ArrayList<>())
                    .add(new ChatMessage(id, peerId, -groupId, true, text, date));
            unread.putIfAbsent(peerId, 0);
            return id;
        }

        void markAsRead(long peerId) {
            unread.put(peerId, 0);
        }

        List<Conversation> conversations() {
            List<Conversation> items = new ArrayList<>();
            for (Long peerId : history.keySet()) {
                ChatMessage last = lastMessage(peerId);
                items.add(new Conversation(peerId, unread.getOrDefault(peerId, 0), last == null ? 0 : last.id()));
            }
            items.sort((a, b) -> {
                int unread = Integer.compare(b.unreadCount() > 0 ? 1 : 0, a.unreadCount() > 0 ? 1 : 0);
                if (unread != 0) {
                    return unread;
                }
                return Long.compare(lastDate(b.peerId()), lastDate(a.peerId()));
            });
            return items;
        }

        List<ChatMessage> history(long peerId) {
            return List.copyOf(history.getOrDefault(peerId, List.of()));
        }

        ChatMessage lastMessage(long peerId) {
            List<ChatMessage> items = history.getOrDefault(peerId, List.of());
            return items.isEmpty() ? null : items.get(items.size() - 1);
        }

        int unreadTotal() {
            return unread.values().stream().mapToInt(Integer::intValue).sum();
        }

        List<Map<String, Object>> profilePayload() {
            List<Map<String, Object>> items = new ArrayList<>();
            for (Profile profile : profiles.values()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", profile.id());
                row.put("first_name", profile.firstName());
                row.put("last_name", profile.lastName());
                row.put("photo_100", profile.photo());
                items.add(row);
            }
            return items;
        }

        Map<String, Object> toVk(ChatMessage message) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", message.id());
            row.put("peer_id", message.peerId());
            row.put("from_id", message.fromId());
            row.put("out", message.outgoing() ? 1 : 0);
            row.put("text", message.text());
            row.put("date", message.date());
            return row;
        }

        public Map<String, Object> groupPayload() {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("id", groupId);
            group.put("name", title);
            group.put("screen_name", screenName);
            group.put("photo_100", "https://example.test/community.png");
            group.put("photo_50", "https://example.test/community.png");
            return group;
        }

        private int historyCount() {
            return history.values().stream().mapToInt(List::size).sum();
        }

        private long lastDate(long peerId) {
            ChatMessage last = lastMessage(peerId);
            return last == null ? 0 : last.date();
        }
    }
}
