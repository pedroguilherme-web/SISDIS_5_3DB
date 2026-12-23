package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

@Entity
@Table(name = "saga_t2_inbox")
@Getter
@Setter
public class SagaT2InboxJpaEntity {

    @Id
    @Column(name = "message_id", length = 128)
    private String messageId;

    @Column(name = "saga_id", nullable = false, length = 128)
    private String sagaId;

    @Column(name = "flight_designator", nullable = false, length = 32)
    private String flightDesignator;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "result_json", nullable = false, columnDefinition = "TEXT")
    private String resultJson;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt;

    @Column(name = "compensated_at")
    private OffsetDateTime compensatedAt;

    protected SagaT2InboxJpaEntity() {}

    public SagaT2InboxJpaEntity(String messageId, String sagaId, String flightDesignator,
                                String status, String resultJson) {
        this.messageId = messageId;
        this.sagaId = sagaId;
        this.flightDesignator = flightDesignator;
        this.status = status;
        this.resultJson = resultJson;
        this.processedAt = OffsetDateTime.now();
    }
}
