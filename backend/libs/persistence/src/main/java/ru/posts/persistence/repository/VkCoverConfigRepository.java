package ru.posts.persistence.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.VkCoverConfigEntity;

public interface VkCoverConfigRepository extends JpaRepository<VkCoverConfigEntity, UUID> {

    List<VkCoverConfigEntity> findByWorkspaceIdOrderByUpdatedAtDesc(UUID workspaceId);

    Optional<VkCoverConfigEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    @Query(
            """
            select c from VkCoverConfigEntity c
            where c.enabled = true
              and (c.nextRunAt is null or c.nextRunAt <= :now)
            order by c.nextRunAt asc nulls first
            """)
    List<VkCoverConfigEntity> findDue(@Param("now") Instant now);
}
