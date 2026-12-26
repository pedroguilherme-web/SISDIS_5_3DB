package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * Reservation of an aircraft instance for the window of a flight operation (SFO Saga, step T3).
 * Projection of the AircraftReserved / ReservationReleased events of the aircraft stream,
 * kept in the same transaction so the turnaround check can query it.
 */
@Entity
@Table(name = "aircraft_reservation", indexes = {
        @Index(name = "idx_reservation_aircraft_window", columnList = "aircraft_registration, status, departure_at, arrival_at"),
        @Index(name = "idx_reservation_saga", columnList = "saga_id")
})
public class AircraftReservationJpaEntity {

    public enum Status { ACTIVE, RELEASED }

    @Id
    @Column(name = "reservation_id", length = 36)
    private String reservationId;

    @Column(name = "saga_id", length = 64, nullable = false)
    private String sagaId;

    @Column(name = "flight_designator", length = 32)
    private String flightDesignator;

    @Column(name = "aircraft_registration", length = 16, nullable = false)
    private String aircraftRegistration;

    @Column(name = "departure_at", nullable = false)
    private Instant departureAt;

    @Column(name = "arrival_at", nullable = false)
    private Instant arrivalAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    @Version
    private Long version;

    protected AircraftReservationJpaEntity() {
    }

    public AircraftReservationJpaEntity(String reservationId, String sagaId, String flightDesignator,
                                        String aircraftRegistration, Instant departureAt, Instant arrivalAt) {
        this.reservationId = reservationId;
        this.sagaId = sagaId;
        this.flightDesignator = flightDesignator;
        this.aircraftRegistration = aircraftRegistration;
        this.departureAt = departureAt;
        this.arrivalAt = arrivalAt;
        this.status = Status.ACTIVE;
        this.createdAt = Instant.now();
    }

    public void release() {
        this.status = Status.RELEASED;
        this.releasedAt = Instant.now();
    }

    public String getReservationId() { return reservationId; }
    public String getSagaId() { return sagaId; }
    public String getFlightDesignator() { return flightDesignator; }
    public String getAircraftRegistration() { return aircraftRegistration; }
    public Instant getDepartureAt() { return departureAt; }
    public Instant getArrivalAt() { return arrivalAt; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReleasedAt() { return releasedAt; }
}
