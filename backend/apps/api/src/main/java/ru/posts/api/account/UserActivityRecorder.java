package ru.posts.api.account;

import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.UserActivityLogEntity;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.repository.UserActivityLogRepository;
import ru.posts.persistence.repository.UserRepository;

@Component
@Profile("!openapi")
public class UserActivityRecorder {

    private final UserActivityLogRepository activityLogRepository;
    private final UserRepository userRepository;

    public UserActivityRecorder(UserActivityLogRepository activityLogRepository, UserRepository userRepository) {
        this.activityLogRepository = activityLogRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public void record(UUID userId, UUID workspaceId, String action, String detail, String ip, String userAgent) {
        if (userId == null || action == null || action.isBlank()) {
            return;
        }
        UserActivityLogEntity entry = new UserActivityLogEntity();
        entry.setUserId(userId);
        entry.setWorkspaceId(workspaceId);
        entry.setAction(action);
        entry.setDetail(detail);
        entry.setIp(ip);
        entry.setUserAgent(userAgent);
        entry.setCreatedAt(Instant.now());
        activityLogRepository.save(entry);
        userRepository.findById(userId).ifPresent(user -> touch(user));
    }

    @Transactional
    public void touch(UserEntity user) {
        user.setLastActivityAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
    }
}
