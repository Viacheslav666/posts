package ru.posts.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkToolJobEntity;

public interface VkToolJobRepository extends JpaRepository<VkToolJobEntity, UUID> {

    List<VkToolJobEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    Optional<VkToolJobEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    List<VkToolJobEntity> findByStatusInOrderByCreatedAtAsc(Collection<String> statuses);

    Optional<VkToolJobEntity> findFirstByChannelIdAndToolAndStatusIn(
            UUID channelId, String tool, Collection<String> statuses);
}
