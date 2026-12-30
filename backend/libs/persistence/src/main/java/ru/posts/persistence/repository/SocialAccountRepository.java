package ru.posts.persistence.repository;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.SocialAccountEntity;

public interface SocialAccountRepository extends JpaRepository<SocialAccountEntity, UUID> {
    List<SocialAccountEntity> findByWorkspaceId(UUID workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SocialAccountEntity a where a.id = :id")
    Optional<SocialAccountEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query(
            """
            select a.id from SocialAccountEntity a
            where a.network = 'vk'
              and a.status = 'active'
              and a.deviceId is not null
              and a.deviceId <> ''
              and a.refreshTokenEnc is not null
              and a.refreshUncertain = false
              and a.tokenExpiresAt is not null
              and a.tokenExpiresAt <= :horizon
            """)
    List<UUID> findVkIdsDueForRefresh(@Param("horizon") Instant horizon);

    @Query(
            """
            select a.id from SocialAccountEntity a
            where a.network = 'vk'
              and a.status = 'active'
              and a.deviceId is not null
              and a.deviceId <> ''
              and a.refreshTokenEnc is not null
              and a.refreshUncertain = false
              and a.refreshRetryCount > 0
              and a.refreshRetryAfter is not null
              and a.refreshRetryAfter <= :now
            """)
    List<UUID> findVkIdsDueForRefreshRetry(@Param("now") Instant now);
}
