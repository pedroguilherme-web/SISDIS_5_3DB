package aisafe.shared.infrastructure.messaging;

import aisafe.aircrafts.cqrs.projections.AircraftProjectionListener;
import aisafe.shared.domain.events.DomainEvent;
import aisafe.shared.infrastructure.messaging.outbox.OutboxMessage;
import aisafe.shared.infrastructure.messaging.outbox.OutboxMessageRepository;
import aisafe.shared.infrastructure.messaging.outbox.OutboxRelay;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Publishes domain events with the Transactional Outbox pattern.
 *
 * <ol>
 *   <li>The event is saved in {@code outbox_message}, inside the use case transaction.</li>
 *   <li>After the commit, this instance applies it to its own read model (read-your-writes, works without RabbitMQ).</li>
 *   <li>{@link OutboxRelay} sends it to RabbitMQ, so the other replicas and services receive it.</li>
 * </ol>
 * If the transaction rolls back, the outbox row disappears too, so no event is sent for a change that never happened.
 */
@Component
public class DomainEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DomainEventPublisher.class);

    private final OutboxMessageRepository outbox;
    private final OutboxRelay relay;
    private final AircraftProjectionListener projection;
    private final ObjectMapper objectMapper = RabbitMQConfig.eventObjectMapper();

    @Value("${aisafe.messaging.instance-id:aircraft-maintenance}")
    private String instanceId = "aircraft-maintenance";

    @Value("${aisafe.rabbitmq.exchange:" + RabbitMQConfig.EXCHANGE_NAME + "}")
    private String exchangeName = RabbitMQConfig.EXCHANGE_NAME;

    public DomainEventPublisher(OutboxMessageRepository outbox, OutboxRelay relay, AircraftProjectionListener projection) {
        this.outbox = outbox;
        this.relay = relay;
        this.projection = projection;
    }

    /** Publishes an event on the shared bus ({@code aisafe.exchange}). */
    public void publish(String routingKey, DomainEvent event) {
        store(exchangeName, routingKey, event);
        afterCommit(() -> {
            projection.apply(routingKey, event);
            relay.publishPending();
        });
    }

    private void store(String exchange, String routingKey, DomainEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            outbox.save(new OutboxMessage(event.getEventId(), exchange, routingKey, event.getClass().getName(), payload, instanceId));
            log.info("Event {} [{}] saved in the outbox with routing key '{}'",
                    event.getEventType(), event.getEventId(), routingKey);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise " + event.getEventType(), e);
        }
    }

    private void afterCommit(Runnable action) {
        Runnable safe = () -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.warn("Post-commit step failed, the outbox relay will retry: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }
}
