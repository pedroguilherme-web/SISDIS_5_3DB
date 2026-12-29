package aisafe.saga.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FlightOperationRepository extends JpaRepository<FlightOperationJpaEntity, String> {
}
