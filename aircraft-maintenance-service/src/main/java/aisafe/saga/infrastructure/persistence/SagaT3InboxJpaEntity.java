package aisafe.saga.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Inbox of the T3 participant: one row per processed message (command or compensation).
 * A message delivered again is answered with the stored reply and changes nothing (idempotency).
 */
@Entity
@Table(name = "saga_t3_inbox", indexes = @Index(name = "idx_t3_inbox_saga_kind", columnList = "saga_id, kind"))
public class SagaT3InboxJpaEntity {

    public static final String COMMAND = "COMMAND";
    public static final String COMPENSATION = "COMPENSATION";

    @Id
    @Column(name = "message_id", length = 64)
    private String messageId;

    @Column(name = "saga_id", length = 64, nullable = false)
    private String sagaId;

    @Column(name = "kind", length = 16, nullable = false)
    private String kind;

    @Lob
    @Column(name = "response_json", nullable = false)
    private String responseJson;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected SagaT3InboxJpaEntity() {
    }

    public SagaT3InboxJpaEntity(String messageId, String sagaId, String kind, String responseJson) {
        this.messageId = messageId;
        this.sagaId = sagaId;
        this.kind = kind;
        this.responseJson = responseJson;
        this.processedAt = Instant.now();
    }

    public String getMessageId() { return messageId; }
    public String getSagaId() { return sagaId; }
    public String getKind() { return kind; }
    public String getResponseJson() { return responseJson; }
    public Instant getProcessedAt() { return processedAt; }
}
