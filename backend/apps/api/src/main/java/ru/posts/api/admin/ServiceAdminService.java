package ru.posts.api.admin;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.common.admin.ServiceAdminIds;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.entity.UserIdentityEntity;
import ru.posts.persistence.entity.WorkspaceEntity;
import ru.posts.persistence.repository.UserIdentityRepository;
import ru.posts.persistence.repository.UserRepository;
import ru.posts.persistence.repository.WorkspaceRepository;

/** Service administrators: {@code users.platform_admin} or {@code POSTS_ADMIN_USER_IDS}. */
@Service
@Profile("!openapi")
public class ServiceAdminService {

    private final UserRepository userRepository;
    private final UserIdentityRepository userIdentityRepository;
    private final WorkspaceRepository workspaceRepository;
    private final Set<String> configuredIds;

    public ServiceAdminService(
            UserRepository userRepository,
            UserIdentityRepository userIdentityRepository,
            WorkspaceRepository workspaceRepository,
            @Value("${posts.admin.user-ids:}") String adminUserIds) {
        this.userRepository = userRepository;
        this.userIdentityRepository = userIdentityRepository;
        this.workspaceRepository = workspaceRepository;
        this.configuredIds = ServiceAdminIds.parse(adminUserIds);
    }

    public boolean isServiceAdmin(UUID userId) {
        if (userId == null) {
            return false;
        }
        return userRepository.findById(userId).map(this::isServiceAdmin).orElse(false);
    }

    public boolean isServiceAdmin(UserEntity user) {
        if (user == null || user.getDeletedAt() != null) {
            return false;
        }
        if (user.isPlatformAdmin()) {
            return true;
        }
        List<String> externalIds = userIdentityRepository.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
                .map(UserIdentityEntity::getProviderUserId)
                .toList();
        return ServiceAdminIds.matches(configuredIds, user.getId(), user.getCabinetId(), externalIds);
    }

    public boolean workspaceHasUnlimitedAccess(UUID workspaceId) {
        if (workspaceId == null) {
            return false;
        }
        return workspaceRepository
                .findByIdAndDeletedAtIsNull(workspaceId)
                .map(this::workspaceHasUnlimitedAccess)
                .orElse(false);
    }

    public boolean workspaceHasUnlimitedAccess(WorkspaceEntity workspace) {
        return workspace != null && isServiceAdmin(workspace.getOwnerUserId());
    }
}
