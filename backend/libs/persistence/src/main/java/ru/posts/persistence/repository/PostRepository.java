package ru.posts.persistence.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.PostEntity;

public interface PostRepository extends JpaRepository<PostEntity, UUID> {

    Optional<PostEntity> findByIdAndDeletedAtIsNull(UUID id);

    List<PostEntity> findByWorkspaceIdAndDeletedAtIsNull(UUID workspaceId);

    List<PostEntity> findByWorkspaceIdAndIdInAndDeletedAtIsNull(UUID workspaceId, Collection<UUID> ids);

    /**
     * Native search with explicit casts so PostgreSQL can type nullable filter params (avoids
     * {@code could not determine data type of parameter $N}).
     */
    @Query(
            value =
                    """
                    SELECT p.* FROM posts p
                    WHERE p.workspace_id = :workspaceId
                      AND p.deleted_at IS NULL
                      AND NOT (
                        p.source_type IN ('grabber', 'rss')
                        AND EXISTS (
                          SELECT 1 FROM publications pub
                          WHERE pub.post_id = p.id
                            AND pub.state = 'cancelled'
                            AND pub.safe_queue_expired_hidden_at IS NOT NULL
                            AND pub.safe_queue_expired_hidden_at <= now()
                        )
                        AND NOT EXISTS (
                          SELECT 1 FROM publications pub
                          WHERE pub.post_id = p.id
                            AND (
                              pub.state <> 'cancelled'
                              OR pub.safe_queue_expired_hidden_at IS NULL
                              OR pub.safe_queue_expired_hidden_at > now()
                            )
                        )
                      )
                      AND (CAST(:fromTs AS timestamptz) IS NULL OR p.scheduled_at >= CAST(:fromTs AS timestamptz))
                      AND (CAST(:toTs AS timestamptz) IS NULL OR p.scheduled_at < CAST(:toTs AS timestamptz))
                      AND (CAST(:status AS text) IS NULL OR p.status = CAST(:status AS text))
                      AND (CAST(:projectId AS uuid) IS NULL OR p.project_id = CAST(:projectId AS uuid))
                      AND (CAST(:authorId AS uuid) IS NULL OR p.author_id = CAST(:authorId AS uuid))
                      AND (
                        CAST(:q AS text) IS NULL
                        OR lower(coalesce(p.title, '')) LIKE lower('%' || CAST(:q AS text) || '%')
                      )
                      AND (
                        CAST(:channelId AS uuid) IS NULL
                        OR EXISTS (
                          SELECT 1 FROM post_variants v
                          WHERE v.post_id = p.id AND v.channel_id = CAST(:channelId AS uuid)
                        )
                      )
                      AND (
                        CAST(:network AS text) IS NULL
                        OR EXISTS (
                          SELECT 1 FROM post_variants v
                          WHERE v.post_id = p.id AND v.network = CAST(:network AS text)
                        )
                      )
                    """,
            nativeQuery = true)
    List<PostEntity> search(
            @Param("workspaceId") UUID workspaceId,
            @Param("fromTs") Instant from,
            @Param("toTs") Instant to,
            @Param("status") String status,
            @Param("projectId") UUID projectId,
            @Param("authorId") UUID authorId,
            @Param("channelId") UUID channelId,
            @Param("network") String network,
            @Param("q") String q);

    /**
     * Calendar range uses the publication instant: succeeded {@code published_at}, otherwise
     * {@code scheduled_at}, otherwise the earliest publication {@code run_at}. Published posts
     * without {@code scheduled_at} still appear.
     */
    @Query(
            value =
                    """
                    SELECT p.* FROM posts p
                    WHERE p.workspace_id = :workspaceId
                      AND p.deleted_at IS NULL
                      AND NOT (
                        p.source_type IN ('grabber', 'rss')
                        AND EXISTS (
                          SELECT 1 FROM publications pub
                          WHERE pub.post_id = p.id
                            AND pub.state = 'cancelled'
                            AND pub.safe_queue_expired_hidden_at IS NOT NULL
                            AND pub.safe_queue_expired_hidden_at <= now()
                        )
                        AND NOT EXISTS (
                          SELECT 1 FROM publications pub
                          WHERE pub.post_id = p.id
                            AND (
                              pub.state <> 'cancelled'
                              OR pub.safe_queue_expired_hidden_at IS NULL
                              OR pub.safe_queue_expired_hidden_at > now()
                            )
                        )
                      )
                      AND (
                        CAST(:fromTs AS timestamptz) IS NULL
                        OR COALESCE(
                          (SELECT MAX(pub.published_at) FROM publications pub
                            WHERE pub.post_id = p.id AND pub.state = 'succeeded'),
                          p.scheduled_at,
                          (SELECT MIN(pub.run_at) FROM publications pub WHERE pub.post_id = p.id)
                        ) >= CAST(:fromTs AS timestamptz)
                      )
                      AND (
                        CAST(:toTs AS timestamptz) IS NULL
                        OR COALESCE(
                          (SELECT MAX(pub.published_at) FROM publications pub
                            WHERE pub.post_id = p.id AND pub.state = 'succeeded'),
                          p.scheduled_at,
                          (SELECT MIN(pub.run_at) FROM publications pub WHERE pub.post_id = p.id)
                        ) < CAST(:toTs AS timestamptz)
                      )
                      AND (CAST(:status AS text) IS NULL OR p.status = CAST(:status AS text))
                      AND (CAST(:projectId AS uuid) IS NULL OR p.project_id = CAST(:projectId AS uuid))
                      AND (CAST(:authorId AS uuid) IS NULL OR p.author_id = CAST(:authorId AS uuid))
                      AND (CAST(:ad AS boolean) IS NULL OR p.is_ad = CAST(:ad AS boolean))
                      AND (
                        CAST(:channelId AS uuid) IS NULL
                        OR EXISTS (
                          SELECT 1 FROM post_variants v
                          WHERE v.post_id = p.id AND v.channel_id = CAST(:channelId AS uuid)
                        )
                      )
                      AND (
                        CAST(:network AS text) IS NULL
                        OR EXISTS (
                          SELECT 1 FROM post_variants v
                          WHERE v.post_id = p.id AND v.network = CAST(:network AS text)
                        )
                      )
                    """,
            nativeQuery = true)
    List<PostEntity> searchCalendar(
            @Param("workspaceId") UUID workspaceId,
            @Param("fromTs") Instant from,
            @Param("toTs") Instant to,
            @Param("status") String status,
            @Param("projectId") UUID projectId,
            @Param("authorId") UUID authorId,
            @Param("channelId") UUID channelId,
            @Param("network") String network,
            @Param("ad") Boolean ad);

    @Query(
            """
            select p from PostEntity p
            where p.deletedAt is null
              and p.deleteTaskAt is not null
              and p.deleteTaskAt <= :now
              and p.status in ('draft', 'scheduled', 'queued', 'paused')
            """)
    List<PostEntity> findDueDeleteTaskAt(@Param("now") Instant now);

    long countByWorkspaceIdAndCreatedAtGreaterThanEqualAndDeletedAtIsNull(UUID workspaceId, Instant createdAt);

    long countByWorkspaceIdAndContentKindAndCreatedAtGreaterThanEqualAndDeletedAtIsNull(
            UUID workspaceId, String contentKind, Instant createdAt);
}
