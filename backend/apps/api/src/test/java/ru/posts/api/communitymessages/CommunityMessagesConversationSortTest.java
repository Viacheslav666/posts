package ru.posts.api.communitymessages;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;

class CommunityMessagesConversationSortTest {

    @Test
    void unreadThreadsStayAboveNewerReadThreads() {
        CommunityMessagesDtos.CommunityConversation unreadOlder =
                conversation(42, 1, Instant.parse("2026-01-01T10:00:00Z"));
        CommunityMessagesDtos.CommunityConversation readNewer =
                conversation(43, 0, Instant.parse("2026-01-01T12:00:00Z"));
        CommunityMessagesDtos.CommunityConversation unreadNewer =
                conversation(44, 2, Instant.parse("2026-01-01T11:00:00Z"));

        List<CommunityMessagesDtos.CommunityConversation> sorted = CommunityMessagesServiceImpl.sortUnreadFirst(
                CommunityMessagesServiceImpl.mergeUnreadFirst(List.of(unreadOlder, unreadNewer), List.of(readNewer)));

        assertThat(sorted)
                .extracting(CommunityMessagesDtos.CommunityConversation::peerId)
                .containsExactly(44L, 42L, 43L);
    }

    private static CommunityMessagesDtos.CommunityConversation conversation(long peerId, int unread, Instant at) {
        return new CommunityMessagesDtos.CommunityConversation(peerId, "Peer " + peerId, null, "text", at, unread);
    }
}
