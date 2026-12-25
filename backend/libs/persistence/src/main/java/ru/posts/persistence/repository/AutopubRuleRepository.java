package ru.posts.persistence.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.AutopubRuleEntity;

public interface AutopubRuleRepository extends JpaRepository<AutopubRuleEntity, UUID> {

    Optional<AutopubRuleEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    List<AutopubRuleEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    List<AutopubRuleEntity> findByWorkspaceIdAndModuleTypeOrderByCreatedAtDesc(UUID workspaceId, String moduleType);

    List<AutopubRuleEntity> findByWorkspaceIdAndChannelIdOrderByCreatedAtDesc(UUID workspaceId, UUID channelId);

    @Query(
            """
            select r from AutopubRuleEntity r
            where r.enabled = true
              and r.nextRunAt is not null
              and r.nextRunAt <= :now
            order by r.nextRunAt asc
            """)
    List<AutopubRuleEntity> findDue(@Param("now") Instant now);
}
