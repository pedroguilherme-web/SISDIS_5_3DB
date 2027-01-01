package aisafe.saga.infrastructure.persistence;

import aisafe.saga.domain.FlightOperationStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.OffsetDateTime;

/** Flight operation of the SFO Saga (local transaction T1; T4 sets SCHEDULED; the compensation of T1 sets REJECTED). */
@Entity
@Table(name = "flight_operation")
@Getter
@Setter
@NoArgsConstructor
public class FlightOperationJpaEntity {

    @Id
    @Column(name = "flight_designator", length = 32)
    private String flightDesignator;

    @Column(nullable = false, length = 10)
    private String flightNumber;

    @Column(nullable = false, length = 3)
    private String originIataCode;

    @Column(nullable = false, length = 3)
    private String destinationIataCode;

    @Column(nullable = false, length = 16)
    private String aircraftRegistration;

    @Column(nullable = false)
    private OffsetDateTime departureDateTime;

    @Column(nullable = false)
    private OffsetDateTime arrivalDateTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private FlightOperationStatus status;

    @Column(nullable = false, length = 64)
    private String sagaId;

    @Column(length = 64)
    private String requestedBy;

    private Instant createdAt;

    private Instant updatedAt;

    @Version
    private long version;
}
