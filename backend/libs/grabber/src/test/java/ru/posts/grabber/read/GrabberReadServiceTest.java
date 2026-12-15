package ru.posts.grabber.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.grabber.fetch.GrabberSourceStatus;
import ru.posts.grabber.fetch.VkWallFetcher;
import ru.posts.grabber.token.GrabberTokenProvider;

class GrabberReadServiceTest {

    private final GrabberTokenProvider tokens = mock(GrabberTokenProvider.class);
    private final VkWallFetcher walls = mock(VkWallFetcher.class);
    private final GrabberReadService reads = new GrabberReadService(tokens, walls);

    @Test
    void missingTokenDoesNotCallVk() {
        when(tokens.resolveVkToken(any(), any())).thenReturn(Optional.empty());
        UUID workspaceId = UUID.randomUUID();

        assertThatThrownBy(() -> reads.preview(workspaceId, null, List.of("-123"), 5))
                .isInstanceOf(GrabberReadException.class)
                .hasMessage(GrabberSourceStatus.TOKEN_MISSING_REASON);
        assertThatThrownBy(() -> reads.resolve(workspaceId, null, List.of("clubname")))
                .isInstanceOf(GrabberReadException.class)
                .hasMessage(GrabberSourceStatus.TOKEN_MISSING_REASON);

        verify(walls, never()).fetch(any(), any(), anyInt());
        verify(walls, never()).resolveCommunityOwnerId(any(), any());
    }

    @Test
    void numericIdsResolveWithoutVk() {
        List<String> resolved = reads.resolve(UUID.randomUUID(), null, List.of("123", "-456", "123"));

        assertThat(resolved).containsExactly("-123", "-456");
        verify(walls, never()).resolveCommunityOwnerId(any(), any());
        verify(tokens, never()).resolveVkToken(any(), any());
    }
}
