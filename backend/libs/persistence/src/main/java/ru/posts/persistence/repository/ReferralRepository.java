package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.ReferralEntity;

public interface ReferralRepository extends JpaRepository<ReferralEntity, UUID> {
    List<ReferralEntity> findByReferrerUserIdOrderByCreatedAtDesc(UUID referrerUserId);

    Optional<ReferralEntity> findByReferredUserId(UUID referredUserId);

    long countByReferrerUserId(UUID referrerUserId);
}
