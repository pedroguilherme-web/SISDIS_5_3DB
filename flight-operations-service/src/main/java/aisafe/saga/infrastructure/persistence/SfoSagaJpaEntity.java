package aisafe.saga.infrastructure.persistence;

import aisafe.saga.domain.SfoSagaState;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Persisted state of one SFO Saga. The orchestrator writes it in every step, so after a restart it knows
 * which command is still waiting for an answer and sends it again (the participants are idempotent).
 */
@Entity
@Table(name = "sfo_saga")
@Getter
@Setter
@NoArgsConstructor
public class SfoSagaJpaEntity {

    @Id
    @Column(length = 64)
    private String sagaId;

    @Column(nullable = false, length = 32, unique = true)
    private String flightDesignator;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SfoSagaState state;

    @Column(length = 120)
    private String aircraftModelName;

    private Integer minimumRunwayLengthMeters;

    /** messageId of the command that is waiting for an answer (T2, T3 or the T2 compensation). */
    @Column(length = 64)
    private String pendingMessageId;

    private Instant pendingSentAt;

    private int attempts;

    @Column(length = 8)
    private String failedStep;

    @Column(length = 64)
    private String reasonCode;

    @Column(length = 500)
    private String reason;

    @Column(length = 64)
    private String reservationId;

    @Column(length = 32)
    private String traceId;

    private Instant startedAt;

    private Instant finishedAt;

    @Version
    private long version;
}
