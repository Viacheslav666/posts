package ru.posts.api.admin;

import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.entity.WorkspaceEntity;
import ru.posts.persistence.repository.UserRepository;

/** Resolves service administrators and unlimited workspace access. */
@Service
@Profile("!openapi")
public class PlatformAccessService {

    private final UserRepository userRepository;
    private final PlatformAdminProperties properties;

    public PlatformAccessService(UserRepository userRepository, PlatformAdminProperties properties) {
        this.userRepository = userRepository;
        this.properties = properties;
    }

    @Transactional
    public UserEntity ensureConfiguredAdmin(UserEntity user) {
        if (user == null || user.getDeletedAt() != null) {
            return user;
        }
        if (properties.contains(user.getId()) && !user.isPlatformAdmin()) {
            user.setPlatformAdmin(true);
            user.setUpdatedAt(Instant.now());
            return userRepository.save(user);
        }
        return user;
    }

    @Transactional(readOnly = true)
    public boolean isPlatformAdmin(UUID userId) {
        if (userId == null) {
            return false;
        }
        if (properties.contains(userId)) {
            return true;
        }
        return userRepository
                .findById(userId)
                .filter(user -> user.getDeletedAt() == null)
                .map(UserEntity::isPlatformAdmin)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean workspaceHasUnlimitedAccess(WorkspaceEntity workspace) {
        return workspace != null && isPlatformAdmin(workspace.getOwnerUserId());
    }
}
