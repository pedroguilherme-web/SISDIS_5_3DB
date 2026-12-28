package aisafe.aircrafts.cqrs.projections;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Position of a projection in the event store: the time of the last event it applied. It lives in the
 * same database as the read model, so replicas that share the read model also share the checkpoint.
 */
@Entity
@Table(name = "projection_checkpoint")
@Getter
@Setter
@NoArgsConstructor
public class ProjectionCheckpoint {

    @Id
    @Column(name = "projection_name", length = 64)
    private String name;

    @Column(name = "last_occurred_at")
    private Instant lastOccurredAt;

    public ProjectionCheckpoint(String name) {
        this.name = name;
    }
}
