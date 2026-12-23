package aisafe.saga.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SagaT2CompensationInboxRepository
        extends JpaRepository<SagaT2CompensationInboxJpaEntity, String> {

    Optional<SagaT2CompensationInboxJpaEntity> findBySagaId(String sagaId);
}
