package ru.posts.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.post.PostDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.grabber.ai.GrabberAiRewriteService;

@ExtendWith(MockitoExtension.class)
class PostRewriteServiceImplTest {

    @Mock
    private WorkspaceAccessService access;

    @Mock
    private GrabberAiRewriteService aiRewriteService;

    private PostRewriteServiceImpl service;
    private UUID userId;
    private UUID workspaceId;

    @BeforeEach
    void setUp() {
        service = new PostRewriteServiceImpl(access, aiRewriteService);
        userId = UUID.randomUUID();
        workspaceId = UUID.randomUUID();
    }

    @Test
    void rewriteReturnsProviderText() {
        when(aiRewriteService.rewritePlain("Исходный текст", "stub", "friendly"))
                .thenReturn(new GrabberAiRewriteService.Attempt(true, "[ai:stub] Исходный текст", 0L, "stub"));

        PostDtos.RewritePostResponse response = service.rewrite(
                userId, new PostDtos.RewritePostRequest(workspaceId, "Исходный текст", "friendly", "stub"));

        verify(access).requirePermission(workspaceId, userId, "posts.update");
        assertThat(response.text()).isEqualTo("[ai:stub] Исходный текст");
        assertThat(response.model()).isEqualTo("stub");
    }

    @Test
    void rewriteUnavailableWhenProviderDisabled() {
        when(aiRewriteService.rewritePlain(any(), any(), any()))
                .thenReturn(GrabberAiRewriteService.Attempt.unchanged("Исходный текст"));

        assertThatThrownBy(() -> service.rewrite(
                        userId, new PostDtos.RewritePostRequest(workspaceId, "Исходный текст", null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(api.getCode()).isEqualTo(ProblemCodes.AI_REWRITE_UNAVAILABLE);
                    assertThat(api.getMessage()).contains("Нейросеть сейчас недоступна");
                });
    }

    @Test
    void rewriteRejectsBlankText() {
        assertThatThrownBy(
                        () -> service.rewrite(userId, new PostDtos.RewritePostRequest(workspaceId, "   ", null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getCode()).isEqualTo(ProblemCodes.VALIDATION_FAILED);
                });
        verify(access).requirePermission(eq(workspaceId), eq(userId), eq("posts.update"));
    }
}
