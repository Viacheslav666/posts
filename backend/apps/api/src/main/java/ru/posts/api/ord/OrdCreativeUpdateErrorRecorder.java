package ru.posts.api.ord;

import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.persistence.repository.OrdCreativeRepository;

/** Commits creative lastError after an ORD update failure, even if the caller transaction rolls back. */
@Component
@Profile("!openapi")
public class OrdCreativeUpdateErrorRecorder {

    private final OrdCreativeRepository creativeRepository;

    public OrdCreativeUpdateErrorRecorder(OrdCreativeRepository creativeRepository) {
        this.creativeRepository = creativeRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persist(UUID creativeId, String message) {
        if (creativeId == null) {
            return;
        }
        creativeRepository.findById(creativeId).ifPresent(creative -> {
            creative.setLastError(message);
            creative.setUpdatedAt(Instant.now());
            if (creative.getErid() != null && !creative.getErid().isBlank()) {
                creative.setStatus("registered");
            } else {
                creative.setStatus("error");
            }
            creativeRepository.save(creative);
        });
    }
}
