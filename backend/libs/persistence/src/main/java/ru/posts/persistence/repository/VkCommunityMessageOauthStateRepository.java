package ru.posts.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.VkCommunityMessageOauthStateEntity;

public interface VkCommunityMessageOauthStateRepository
        extends JpaRepository<VkCommunityMessageOauthStateEntity, String> {}
