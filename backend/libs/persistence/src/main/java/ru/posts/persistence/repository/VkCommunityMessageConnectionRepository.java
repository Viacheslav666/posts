package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkCommunityMessageConnectionEntity;

public interface VkCommunityMessageConnectionRepository
        extends JpaRepository<VkCommunityMessageConnectionEntity, UUID> {

    List<VkCommunityMessageConnectionEntity> findByWorkspaceIdOrderByTitleAsc(UUID workspaceId);

    Optional<VkCommunityMessageConnectionEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    Optional<VkCommunityMessageConnectionEntity> findByWorkspaceIdAndVkGroupId(UUID workspaceId, long vkGroupId);
}
