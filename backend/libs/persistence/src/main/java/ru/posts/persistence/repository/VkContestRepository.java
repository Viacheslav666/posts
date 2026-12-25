package ru.posts.persistence.repository;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.VkContestEntity;

public interface VkContestRepository extends JpaRepository<VkContestEntity, UUID> {

    List<VkContestEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    Optional<VkContestEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    List<VkContestEntity> findByChannelIdAndEnabledTrue(UUID channelId);

    Optional<VkContestEntity> findFirstByChannelIdAndPostIdAndEnabledTrue(UUID channelId, String postId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from VkContestEntity c where c.id = :id")
    Optional<VkContestEntity> findByIdForUpdate(@Param("id") UUID id);
}
