package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

@Entity
@Table(name = "saga_t2_compensation_inbox")
@Getter
@Setter
public class SagaT2CompensationInboxJpaEntity {

    @Id
    @Column(name = "compensation_key", length = 128)
    private String compensationKey;

    @Column(name = "saga_id", nullable = false, length = 128)
    private String sagaId;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "result_json", nullable = false, columnDefinition = "TEXT")
    private String resultJson;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt;

    protected SagaT2CompensationInboxJpaEntity() {}

    public SagaT2CompensationInboxJpaEntity(String compensationKey, String sagaId,
                                            String correlationId, String status, String resultJson) {
        this.compensationKey = compensationKey;
        this.sagaId = sagaId;
        this.correlationId = correlationId;
        this.status = status;
        this.resultJson = resultJson;
        this.processedAt = OffsetDateTime.now();
    }
}
