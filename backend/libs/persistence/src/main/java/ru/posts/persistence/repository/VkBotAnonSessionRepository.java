package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkBotAnonSessionEntity;

public interface VkBotAnonSessionRepository extends JpaRepository<VkBotAnonSessionEntity, UUID> {

    Optional<VkBotAnonSessionEntity> findByChannelIdAndUserId(UUID channelId, long userId);

    List<VkBotAnonSessionEntity> findByChannelIdAndStatusOrderByCreatedAtAsc(UUID channelId, String status);

    List<VkBotAnonSessionEntity> findByConfigId(UUID configId);
}
