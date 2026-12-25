package ru.posts.api.post;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.post.PostDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.grabber.ai.GrabberAiRewriteService;

@Service
@Profile("!openapi")
public class PostRewriteServiceImpl implements PostRewriteService {

    static final String UNAVAILABLE_MESSAGE =
            "Нейросеть сейчас недоступна. Текст поста не изменён. Проверьте настройки или попробуйте позже.";

    private final WorkspaceAccessService access;
    private final GrabberAiRewriteService aiRewriteService;

    public PostRewriteServiceImpl(WorkspaceAccessService access, GrabberAiRewriteService aiRewriteService) {
        this.access = access;
        this.aiRewriteService = aiRewriteService;
    }

    @Override
    public PostDtos.RewritePostResponse rewrite(UUID userId, PostDtos.RewritePostRequest request) {
        access.requirePermission(request.workspaceId(), userId, "posts.update");
        String text = request.text() == null ? "" : request.text().trim();
        if (text.isEmpty()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ProblemCodes.VALIDATION_FAILED,
                    "Введите текст поста, чтобы сделать рерайт.");
        }
        GrabberAiRewriteService.Attempt attempt = aiRewriteService.rewritePlain(text, request.model(), request.tone());
        if (attempt == null
                || !attempt.applied()
                || attempt.text() == null
                || attempt.text().isBlank()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY, ProblemCodes.AI_REWRITE_UNAVAILABLE, UNAVAILABLE_MESSAGE);
        }
        return new PostDtos.RewritePostResponse(attempt.text(), attempt.model());
    }
}
