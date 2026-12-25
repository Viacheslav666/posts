package ru.posts.api.post;

import java.util.UUID;
import ru.posts.api.web.dto.post.PostDtos;

public interface PostRewriteService {

    PostDtos.RewritePostResponse rewrite(UUID userId, PostDtos.RewritePostRequest request);
}
