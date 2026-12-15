package ru.posts.persistence.repository;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.GrabberSourceCheckpointEntity;

public interface GrabberSourceCheckpointRepository extends JpaRepository<GrabberSourceCheckpointEntity, UUID> {

    Optional<GrabberSourceCheckpointEntity> findByRuleIdAndOwnerId(UUID ruleId, String ownerId);
}
