package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkBotEventLogEntity;

public interface VkBotEventLogRepository extends JpaRepository<VkBotEventLogEntity, UUID> {

    Optional<VkBotEventLogEntity> findFirstByChannelIdAndEventId(UUID channelId, String eventId);

    List<VkBotEventLogEntity> findByConfigIdOrderByCreatedAtDesc(UUID configId, Pageable pageable);

    List<VkBotEventLogEntity> findByChannelIdOrderByCreatedAtDesc(UUID channelId, Pageable pageable);
}
