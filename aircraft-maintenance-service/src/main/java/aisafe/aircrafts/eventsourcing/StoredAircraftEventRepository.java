package aisafe.aircrafts.eventsourcing;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface StoredAircraftEventRepository extends JpaRepository<StoredAircraftEvent, String> {

    List<StoredAircraftEvent> findByStreamIdOrderByVersionAsc(String streamId);

    List<StoredAircraftEvent> findByStreamIdAndVersionGreaterThanOrderByVersionAsc(String streamId, long version);

    List<StoredAircraftEvent> findByStreamIdAndOccurredAtLessThanEqualOrderByVersionAsc(String streamId, Instant occurredAt);

    List<StoredAircraftEvent> findByStreamIdAndVersionGreaterThanAndOccurredAtLessThanEqualOrderByVersionAsc(
            String streamId, long version, Instant occurredAt);

    Optional<StoredAircraftEvent> findTopByStreamIdOrderByVersionDesc(String streamId);

    List<StoredAircraftEvent> findAllByOrderByOccurredAtAscVersionAsc();

    List<StoredAircraftEvent> findTop500ByOccurredAtGreaterThanEqualOrderByOccurredAtAscVersionAsc(Instant from);
}
