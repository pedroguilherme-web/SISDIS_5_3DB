package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;

public interface DepartureSlotRepository extends JpaRepository<DepartureSlotJpaEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from DepartureSlotJpaEntity s
            where s.airportCode = :airportCode and s.departureHour = :departureHour
            """)
    Optional<DepartureSlotJpaEntity> findLocked(
            @Param("airportCode") String airportCode,
            @Param("departureHour") OffsetDateTime departureHour);
}
