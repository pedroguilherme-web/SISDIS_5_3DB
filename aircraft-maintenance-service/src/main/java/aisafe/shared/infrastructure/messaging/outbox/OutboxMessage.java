package aisafe.shared.infrastructure.messaging.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Transactional Outbox. The event is saved here in the same transaction as the change to the aircraft or
 * maintenance record. {@link OutboxRelay} sends it to RabbitMQ afterwards. If the broker is down the row
 * stays here and is sent later, so a committed change never loses its event.
 */
@Entity
@Table(name = "outbox_message")
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long sequenceNumber;

    @Column(nullable = false, unique = true, length = 64)
    private String messageId;

    @Column(nullable = false)
    private String exchangeName;

    @Column(nullable = false)
    private String routingKey;

    @Column(nullable = false)
    private String messageType;

    @Lob
    @Column(nullable = false)
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    /** Replica that wrote the row. With a database shared by the replicas, each relay sends only its own rows. */
    @Column(length = 64)
    private String sourceInstance;

    private Instant publishedAt;

    private int attempts;

    @Column(length = 500)
    private String lastError;

    protected OutboxMessage() {
    }

    public OutboxMessage(String messageId, String exchangeName, String routingKey, String messageType, String payload) {
        this(messageId, exchangeName, routingKey, messageType, payload, null);
    }

    public OutboxMessage(String messageId, String exchangeName, String routingKey, String messageType, String payload,
                         String sourceInstance) {
        this.sourceInstance = sourceInstance;
        this.messageId = messageId;
        this.exchangeName = exchangeName;
        this.routingKey = routingKey;
        this.messageType = messageType;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public void markPublished() {
        this.publishedAt = Instant.now();
        this.attempts++;
        this.lastError = null;
    }

    public void markFailed(String error) {
        this.attempts++;
        this.lastError = error != null && error.length() > 500 ? error.substring(0, 500) : error;
    }

    public Long getSequenceNumber() {
        return sequenceNumber;
    }

    public String getMessageId() {
        return messageId;
    }

    public String getExchangeName() {
        return exchangeName;
    }

    public String getRoutingKey() {
        return routingKey;
    }

    public String getMessageType() {
        return messageType;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getSourceInstance() {
        return sourceInstance;
    }

    public String getLastError() {
        return lastError;
    }
}
