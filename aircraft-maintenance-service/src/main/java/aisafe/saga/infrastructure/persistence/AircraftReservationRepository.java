package aisafe.saga.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AircraftReservationRepository extends JpaRepository<AircraftReservationJpaEntity, String> {

    /**
     * Active reservations of the aircraft that are too close to the window [departure, arrival]:
     * the caller passes the window already widened by the minimum turnaround on both sides.
     */
    @Query("select r from AircraftReservationJpaEntity r "
            + "where r.aircraftRegistration = :registration and r.status = 'ACTIVE' "
            + "and r.departureAt < :windowEnd and r.arrivalAt > :windowStart")
    List<AircraftReservationJpaEntity> findConflicting(@Param("registration") String registration,
                                                       @Param("windowStart") Instant windowStart,
                                                       @Param("windowEnd") Instant windowEnd);

    Optional<AircraftReservationJpaEntity> findFirstBySagaIdAndStatus(String sagaId, AircraftReservationJpaEntity.Status status);

    List<AircraftReservationJpaEntity> findByAircraftRegistrationOrderByDepartureAtAsc(String registration);
}
