package ru.posts.ord.reporting;

import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.jdbc.OrdMarkedPostRegistryJdbc;
import ru.posts.persistence.jdbc.ScheduledActionLifecycleJdbc;

/**
 * Safety-net job: ensure marked posts get a delete action after the display period (default 30 days)
 * and keep registry status in sync via scheduled_actions + display_ended_at.
 */
@Profile("!openapi")
@Service
public class OrdMarkedPostAutodeleteService {

    private static final Logger log = LoggerFactory.getLogger(OrdMarkedPostAutodeleteService.class);

    private final OrdMarkedPostRegistryJdbc registryJdbc;
    private final ScheduledActionLifecycleJdbc actionsJdbc;

    public OrdMarkedPostAutodeleteService(
            OrdMarkedPostRegistryJdbc registryJdbc, ScheduledActionLifecycleJdbc actionsJdbc) {
        this.registryJdbc = registryJdbc;
        this.actionsJdbc = actionsJdbc;
    }

    @Transactional
    public int enqueueDueDeletes(Instant now) {
        Instant at = now == null ? Instant.now() : now;
        List<OrdMarkedPostRegistryJdbc.DuePublication> due = registryJdbc.findDuePublications(at);
        int created = 0;
        for (OrdMarkedPostRegistryJdbc.DuePublication row : due) {
            String remote = row.remotePostId() == null ? "" : row.remotePostId();
            actionsJdbc.insertAction(
                    row.publicationId(),
                    row.publicationRunAt(),
                    row.workspaceId(),
                    "delete",
                    at,
                    "{\"remotePostId\":\"" + escape(remote) + "\"}");
            created++;
        }
        if (created > 0) {
            log.info("ORD marked-post autodelete enqueued count={}", created);
        }
        return created;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
