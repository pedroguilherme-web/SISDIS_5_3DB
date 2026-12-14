package aisafe.aircrafts.eventsourcing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Periodic state snapshot for an aircraft event stream to bound replay cost.
 */
@Entity
@Table(
        name = "aircraft_snapshots",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_aircraft_snapshot_stream_version",
                columnNames = {"stream_id", "version"}
        ),
        indexes = @Index(name = "idx_aircraft_snapshot_stream_version", columnList = "stream_id, version")
)
@Getter
@NoArgsConstructor
public class AircraftSnapshotEntity {

    @Id
    @Column(name = "snapshot_id", length = 36, nullable = false, updatable = false)
    private String snapshotId;

    @Column(name = "stream_id", length = 32, nullable = false, updatable = false)
    private String streamId;

    @Column(name = "version", nullable = false, updatable = false)
    private long version;

    @Lob
    @Column(name = "state_payload", nullable = false, updatable = false)
    private String statePayload;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public AircraftSnapshotEntity(String streamId, long version, String statePayload, Instant createdAt) {
        this.snapshotId = UUID.randomUUID().toString();
        this.streamId = streamId;
        this.version = version;
        this.statePayload = statePayload;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }
}
