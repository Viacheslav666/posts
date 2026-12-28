package ru.posts.persistence.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.WallAuditFindingEntity;

public interface WallAuditFindingRepository extends JpaRepository<WallAuditFindingEntity, UUID> {

    Optional<WallAuditFindingEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    Optional<WallAuditFindingEntity> findByWorkspaceIdAndOwnerIdAndPostId(UUID workspaceId, long ownerId, long postId);

    List<WallAuditFindingEntity> findByWorkspaceIdAndIdIn(UUID workspaceId, Collection<UUID> ids);

    List<WallAuditFindingEntity> findByStatusOrderByUpdatedAtAsc(String status, Pageable pageable);

    Optional<WallAuditFindingEntity> findFirstByWorkspaceIdAndStatusOrderByUpdatedAtAsc(
            UUID workspaceId, String status);

    @Query("select distinct f.workspaceId from WallAuditFindingEntity f where f.status = :status")
    List<UUID> findDistinctWorkspaceIdsByStatus(@Param("status") String status);

    long countByWorkspaceIdAndStatus(UUID workspaceId, String status);

    List<WallAuditFindingEntity> findByWorkspaceIdAndStatus(UUID workspaceId, String status);

    List<WallAuditFindingEntity> findByWorkspaceIdAndStatusIn(UUID workspaceId, Collection<String> statuses);

    List<WallAuditFindingEntity> findByWorkspaceId(UUID workspaceId);

    void deleteByWorkspaceId(UUID workspaceId);

    @Query(
            """
            select f from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId
              and f.status = :status
              and f.postedAt >= :fromTs
              and f.postedAt < :toTs
            """)
    List<WallAuditFindingEntity> search(
            @Param("workspaceId") UUID workspaceId,
            @Param("status") String status,
            @Param("fromTs") Instant fromTs,
            @Param("toTs") Instant toTs,
            Pageable pageable);

    @Query(
            """
            select count(f) from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId
              and f.status = :status
              and f.postedAt >= :fromTs
              and f.postedAt < :toTs
            """)
    long countSearch(
            @Param("workspaceId") UUID workspaceId,
            @Param("status") String status,
            @Param("fromTs") Instant fromTs,
            @Param("toTs") Instant toTs);

    @Query(
            """
            select f.postedAt from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId and f.status = :status
            """)
    List<Instant> postedAtForStatus(@Param("workspaceId") UUID workspaceId, @Param("status") String status);

    @Query(
            """
            select f from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId
              and f.status in :statuses
              and f.postedAt >= :fromTs
              and f.postedAt < :toTs
            """)
    List<WallAuditFindingEntity> searchStatuses(
            @Param("workspaceId") UUID workspaceId,
            @Param("statuses") Collection<String> statuses,
            @Param("fromTs") Instant fromTs,
            @Param("toTs") Instant toTs,
            Pageable pageable);

    @Query(
            """
            select count(f) from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId
              and f.status in :statuses
              and f.postedAt >= :fromTs
              and f.postedAt < :toTs
            """)
    long countSearchStatuses(
            @Param("workspaceId") UUID workspaceId,
            @Param("statuses") Collection<String> statuses,
            @Param("fromTs") Instant fromTs,
            @Param("toTs") Instant toTs);

    @Query(
            """
            select f.postedAt from WallAuditFindingEntity f
            where f.workspaceId = :workspaceId and f.status in :statuses
            """)
    List<Instant> postedAtForStatuses(
            @Param("workspaceId") UUID workspaceId, @Param("statuses") Collection<String> statuses);
}
