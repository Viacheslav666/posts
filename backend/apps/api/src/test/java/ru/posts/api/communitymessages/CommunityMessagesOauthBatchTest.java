package ru.posts.api.communitymessages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.posts.api.error.ApiException;
import ru.posts.api.web.dto.communitymessages.CommunityMessagesDtos;

class CommunityMessagesOauthBatchTest {

    @Test
    void mergesSingleAndBatchGroupIdsWithoutDuplicates() {
        List<Long> ids = CommunityMessagesServiceImpl.resolveOauthGroupIds(
                new CommunityMessagesDtos.CommunityMessagesOauthStartRequest(
                        "http://localhost/callback", 501L, List.of(501L, 503L)));
        assertThat(ids).containsExactly(501L, 503L);
    }

    @Test
    void rejectsNonPositiveGroupIds() {
        assertThatThrownBy(() -> CommunityMessagesServiceImpl.resolveOauthGroupIds(
                        new CommunityMessagesDtos.CommunityMessagesOauthStartRequest(
                                "http://localhost/callback", 0L, null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void collectsUniqueCallbackTokens() {
        List<String> tokens = CommunityMessagesServiceImpl.resolveOauthTokens(
                new CommunityMessagesDtos.CommunityMessagesOauthCallbackRequest(
                        "state", "token-a", List.of("token-a", "token-b")));
        assertThat(tokens).containsExactly("token-a", "token-b");
    }

    @Test
    void oauthBatchLimitIsFifteen() {
        assertThat(CommunityMessagesServiceImpl.MAX_GROUPS_PER_OAUTH_BATCH).isEqualTo(15);
    }
}
