package ru.posts.persistence.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.posts.persistence.entity.PaymentEntity;

public interface PaymentRepository extends JpaRepository<PaymentEntity, UUID> {
    Optional<PaymentEntity> findByProviderPaymentId(String providerPaymentId);

    Optional<PaymentEntity> findByIdempotenceKey(String idempotenceKey);

    List<PaymentEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    @Query(
            """
            select coalesce(sum(p.amountKopecks), 0) from PaymentEntity p
            where p.workspaceId in :workspaceIds and p.status = 'succeeded'
            """)
    long sumSucceededAmountKopecksByWorkspaceIdIn(@Param("workspaceIds") Collection<UUID> workspaceIds);
}
