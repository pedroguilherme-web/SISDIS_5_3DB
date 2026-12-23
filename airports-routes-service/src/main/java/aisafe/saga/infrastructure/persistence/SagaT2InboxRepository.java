package aisafe.saga.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SagaT2InboxRepository extends JpaRepository<SagaT2InboxJpaEntity, String> {
    java.util.Optional<SagaT2InboxJpaEntity> findBySagaId(String sagaId);
}
