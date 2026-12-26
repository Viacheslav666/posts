package ru.posts.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.WallAuditJobEntity;

public interface WallAuditJobRepository extends JpaRepository<WallAuditJobEntity, UUID> {

    List<WallAuditJobEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    Optional<WallAuditJobEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    Optional<WallAuditJobEntity> findFirstByWorkspaceIdAndStatusInOrderByCreatedAtDesc(
            UUID workspaceId, Collection<String> statuses);

    List<WallAuditJobEntity> findByStatusInOrderByCreatedAtAsc(Collection<String> statuses);

    List<WallAuditJobEntity> findByStatusInOrderByUpdatedAtAsc(Collection<String> statuses);

    List<WallAuditJobEntity> findByDeleteRequestedTrueAndStatusIn(Collection<String> statuses);
}
