package ru.posts.persistence.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.GrabberRunEntity;

public interface GrabberRunRepository extends JpaRepository<GrabberRunEntity, UUID> {

    List<GrabberRunEntity> findByRuleIdOrderByStartedAtDesc(UUID ruleId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from GrabberRunEntity r where r.ruleId = :ruleId")
    int deleteByRuleId(@Param("ruleId") UUID ruleId);

    Optional<GrabberRunEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    long countByRuleIdAndTriggerAndStartedAtAfter(UUID ruleId, String trigger, Instant after);
}
