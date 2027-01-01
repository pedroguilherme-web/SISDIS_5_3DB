package aisafe.saga.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SagaT3InboxRepository extends JpaRepository<SagaT3InboxJpaEntity, String> {

    boolean existsBySagaIdAndKind(String sagaId, String kind);
}
