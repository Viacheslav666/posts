package ru.posts.persistence.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkBotConfigEntity;

public interface VkBotConfigRepository extends JpaRepository<VkBotConfigEntity, UUID> {

    List<VkBotConfigEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    List<VkBotConfigEntity> findByChannelIdAndEnabledTrue(UUID channelId);

    List<VkBotConfigEntity> findByChannelId(UUID channelId);

    Optional<VkBotConfigEntity> findByChannelIdAndBotType(UUID channelId, String botType);

    Optional<VkBotConfigEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);
}
