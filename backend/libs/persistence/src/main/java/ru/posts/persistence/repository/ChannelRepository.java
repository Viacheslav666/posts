package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.ChannelEntity;

public interface ChannelRepository extends JpaRepository<ChannelEntity, UUID> {
    @Query(
            value =
                    """
            SELECT c.id FROM channels c JOIN social_accounts a ON a.id=c.social_account_id AND a.workspace_id=c.workspace_id
            WHERE c.workspace_id=:workspace AND c.id IN (:ids) AND c.network='vk'
              AND c.deleted_at IS NULL AND c.status IN ('active','reauth_required')
              AND (a.publishing_paused OR a.refresh_uncertain OR a.connection_state='REAUTH_REQUIRED')
            """,
            nativeQuery = true)
    List<UUID> pausedVkTargets(@Param("workspace") UUID workspace, @Param("ids") List<UUID> ids);

    List<ChannelEntity> findByWorkspaceIdAndDeletedAtIsNull(UUID workspaceId);

    Optional<ChannelEntity> findByWorkspaceIdAndNetworkAndExternalId(
            UUID workspaceId, String network, String externalId);

    Optional<ChannelEntity> findByIdAndDeletedAtIsNull(UUID id);

    @Query(
            """
            select count(c) from ChannelEntity c
            where c.workspaceId = :workspaceId
              and c.deletedAt is null
              and c.status <> 'disabled'
            """)
    long countActiveByWorkspaceId(@Param("workspaceId") UUID workspaceId);

    long countByBotIdAndDeletedAtIsNull(UUID botId);

    List<ChannelEntity> findByNetworkAndExternalIdAndDeletedAtIsNull(String network, String externalId);

    List<ChannelEntity> findByBotIdAndDeletedAtIsNull(UUID botId);

    List<ChannelEntity> findBySocialAccountIdAndDeletedAtIsNull(UUID socialAccountId);
}
