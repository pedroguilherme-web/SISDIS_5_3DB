package aisafe.aircrafts.eventsourcing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable domain event persisted in the append-only aircraft event store.
 */
@Entity
@Table(
        name = "aircraft_event_store",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_aircraft_stream_version",
                columnNames = {"stream_id", "version"}
        ),
        indexes = {
                @Index(name = "idx_aircraft_event_stream_version", columnList = "stream_id, version"),
                @Index(name = "idx_aircraft_event_stream_occurred", columnList = "stream_id, occurred_at")
        }
)
@Getter
@NoArgsConstructor
public class StoredAircraftEvent {

    @Id
    @Column(name = "event_id", length = 36, nullable = false, updatable = false)
    private String eventId;

    @Column(name = "stream_id", length = 32, nullable = false, updatable = false)
    private String streamId;

    @Column(name = "version", nullable = false, updatable = false)
    private long version;

    @Column(name = "event_type", length = 100, nullable = false, updatable = false)
    private String eventType;

    @Column(name = "schema_version", nullable = false, updatable = false)
    private int schemaVersion;

    @Lob
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @Column(name = "principal", length = 128, nullable = false, updatable = false)
    private String principal;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    public StoredAircraftEvent(String streamId,
                               long version,
                               String eventType,
                               int schemaVersion,
                               String payload,
                               String correlationId,
                               String principal,
                               Instant occurredAt) {
        this.eventId = UUID.randomUUID().toString();
        this.streamId = streamId;
        this.version = version;
        this.eventType = eventType;
        this.schemaVersion = schemaVersion;
        this.payload = payload;
        this.correlationId = correlationId;
        this.principal = (principal != null && !principal.isBlank()) ? principal : "system";
        this.occurredAt = occurredAt != null ? occurredAt : Instant.now();
    }
}
