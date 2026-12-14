package aisafe.aircrafts.eventsourcing;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface AircraftSnapshotRepository extends JpaRepository<AircraftSnapshotEntity, String> {

    Optional<AircraftSnapshotEntity> findTopByStreamIdOrderByVersionDesc(String streamId);

    Optional<AircraftSnapshotEntity> findTopByStreamIdAndCreatedAtLessThanEqualOrderByVersionDesc(String streamId, Instant createdAt);
}
