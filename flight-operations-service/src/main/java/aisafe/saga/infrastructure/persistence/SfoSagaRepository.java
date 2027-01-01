package aisafe.saga.infrastructure.persistence;

import aisafe.saga.domain.SfoSagaState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SfoSagaRepository extends JpaRepository<SfoSagaJpaEntity, String> {

    Optional<SfoSagaJpaEntity> findByFlightDesignator(String flightDesignator);

    List<SfoSagaJpaEntity> findTop50ByStateInAndPendingSentAtBefore(Collection<SfoSagaState> states, Instant before);
}
