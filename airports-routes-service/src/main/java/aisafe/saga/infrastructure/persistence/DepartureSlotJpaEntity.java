package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

@Entity
@Table(name = "departure_slot",
        uniqueConstraints = @UniqueConstraint(name = "uk_departure_slot_hour",
                columnNames = {"airport_code", "departure_hour"}))
@Getter
@Setter
public class DepartureSlotJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "airport_code", nullable = false, length = 3)
    private String airportCode;

    @Column(name = "departure_hour", nullable = false)
    private OffsetDateTime departureHour;

    @Column(name = "reserved_count", nullable = false)
    private Integer reservedCount;

    @Column(nullable = false)
    private Integer capacity;

    @Version
    private Long version;

    protected DepartureSlotJpaEntity() {}

    public DepartureSlotJpaEntity(String airportCode, OffsetDateTime departureHour, int capacity) {
        this.airportCode = airportCode;
        this.departureHour = departureHour;
        this.reservedCount = 0;
        this.capacity = capacity;
    }
}
