package ru.posts.persistence.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.AutopubHistoryEntity;

public interface AutopubHistoryRepository extends JpaRepository<AutopubHistoryEntity, UUID> {

    boolean existsByRuleIdAndItemDedupKeyAndStatusIn(UUID ruleId, String itemDedupKey, List<String> statuses);

    List<AutopubHistoryEntity> findTop50ByRuleIdOrderByCreatedAtDesc(UUID ruleId);

    List<AutopubHistoryEntity> findByRuleIdAndStatusOrderByCreatedAtDesc(UUID ruleId, String status);
}
