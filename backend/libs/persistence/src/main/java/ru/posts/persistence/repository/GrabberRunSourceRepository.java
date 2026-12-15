package ru.posts.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.posts.persistence.entity.GrabberRunSourceEntity;

public interface GrabberRunSourceRepository extends JpaRepository<GrabberRunSourceEntity, UUID> {

    List<GrabberRunSourceEntity> findByRunIdOrderByCreatedAtAsc(UUID runId);

    List<GrabberRunSourceEntity> findByRunIdIn(Collection<UUID> runIds);
}
