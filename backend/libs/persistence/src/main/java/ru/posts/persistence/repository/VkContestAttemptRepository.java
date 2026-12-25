package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkContestAttemptEntity;

public interface VkContestAttemptRepository extends JpaRepository<VkContestAttemptEntity, UUID> {

    List<VkContestAttemptEntity> findByContestIdOrderByCreatedAtDesc(UUID contestId);

    long countByContestIdAndVkUserId(UUID contestId, String vkUserId);

    Optional<VkContestAttemptEntity> findByContestIdAndCommentId(UUID contestId, String commentId);

    long countByContestId(UUID contestId);

    long countByContestIdAndPrizeWonIsNotNull(UUID contestId);

    List<VkContestAttemptEntity> findByContestIdAndPrizeWonIsNotNullOrderByCreatedAtAsc(UUID contestId);
}
