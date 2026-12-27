package ru.posts.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.WallAuditGroupProgressEntity;

public interface WallAuditGroupProgressRepository extends JpaRepository<WallAuditGroupProgressEntity, UUID> {

    List<WallAuditGroupProgressEntity> findByWorkspaceId(UUID workspaceId);

    Optional<WallAuditGroupProgressEntity> findByWorkspaceIdAndChannelId(UUID workspaceId, UUID channelId);

    List<WallAuditGroupProgressEntity> findByWorkspaceIdAndChannelIdIn(UUID workspaceId, Collection<UUID> channelIds);

    void deleteByWorkspaceId(UUID workspaceId);
}
