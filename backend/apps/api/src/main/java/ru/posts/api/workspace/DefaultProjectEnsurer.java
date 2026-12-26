package ru.posts.api.workspace;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.entity.ProjectEntity;
import ru.posts.persistence.repository.ProjectRepository;
import ru.posts.persistence.repository.WorkspaceRepository;

/**
 * Guarantees every workspace has at least one project so automations such as the grabber can start
 * without a manual project step. Existing production workspaces with zero projects are repaired on
 * the next project list.
 */
@Service
@Profile("!openapi")
public class DefaultProjectEnsurer {

    public static final String DEFAULT_NAME = "Основной";
    public static final String DEFAULT_COLOR = "#3B82F6";

    private final WorkspaceRepository workspaceRepository;
    private final ProjectRepository projectRepository;

    public DefaultProjectEnsurer(WorkspaceRepository workspaceRepository, ProjectRepository projectRepository) {
        this.workspaceRepository = workspaceRepository;
        this.projectRepository = projectRepository;
    }

    @Transactional
    public ProjectEntity ensure(UUID workspaceId) {
        var lockedWorkspace =
                workspaceRepository.findByIdForUpdate(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
        if (lockedWorkspace.getDeletedAt() != null) {
            throw WorkspaceAccessService.notFound();
        }
        List<ProjectEntity> existing = projectRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        Instant now = Instant.now();
        ProjectEntity project = new ProjectEntity();
        project.setWorkspaceId(workspaceId);
        project.setName(DEFAULT_NAME);
        project.setColor(DEFAULT_COLOR);
        project.setCreatedAt(now);
        project.setUpdatedAt(now);
        return projectRepository.save(project);
    }
}
