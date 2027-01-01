package aisafe.shared.infrastructure.messaging.outbox;

import aisafe.shared.infrastructure.messaging.RabbitMQConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Sends the outbox rows to RabbitMQ, oldest first. Runs right after each commit and every few seconds,
 * so rows left behind while the broker was down are sent when it comes back.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration KEEP_PUBLISHED = Duration.ofHours(24);

    private final OutboxMessageRepository outbox;
    private final RabbitTemplate rabbitTemplate;
    private final TransactionTemplate transactions;
    private final String instanceId;
    private final ReentrantLock running = new ReentrantLock();
    private volatile boolean brokerDown;
    private Duration orphanAfter = Duration.ofSeconds(30);

    public OutboxRelay(OutboxMessageRepository outbox,
                       RabbitTemplate rabbitTemplate,
                       PlatformTransactionManager transactionManager,
                       @Value("${aisafe.messaging.instance-id:aircraft-maintenance}") String instanceId) {
        this.outbox = outbox;
        this.rabbitTemplate = rabbitTemplate;
        this.transactions = new TransactionTemplate(transactionManager);
        // Runs after the use case transaction committed, so it needs a transaction of its own.
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.instanceId = instanceId;
    }

    @Scheduled(fixedDelayString = "${aisafe.outbox.relay-interval:PT2S}", initialDelayString = "PT5S")
    public int publishPending() {
        if (!running.tryLock()) {
            return 0;
        }
        try {
            int published = 0;
            List<OutboxMessage> pending;
            do {
                pending = transactions.execute(status -> outbox.findTop100BySourceInstanceAndPublishedAtIsNullOrderBySequenceNumberAsc(instanceId));
                if (pending == null) {
                    return published;
                }
                for (OutboxMessage message : pending) {
                    // Stops at the first failure, so the events never leave out of order.
                    if (!publish(message)) {
                        return published;
                    }
                    published++;
                }
            } while (pending.size() == 100);
            return published + publishOrphans();
        } finally {
            running.unlock();
        }
    }

    /**
     * In Kubernetes a pod can stop (scale down, crash) with events still in the outbox. Rows of another
     * replica that are older than {@code aisafe.outbox.orphan-after} are published by this one. If both
     * publish the same row the consumers see a duplicate, which they ignore (idempotent projections).
     */
    private int publishOrphans() {
        List<OutboxMessage> orphans = transactions.execute(status -> outbox
                .findTop100BySourceInstanceNotAndPublishedAtIsNullAndCreatedAtBeforeOrderBySequenceNumberAsc(
                        instanceId, java.time.Instant.now().minus(orphanAfter)));
        int published = 0;
        if (orphans != null) {
            for (OutboxMessage message : orphans) {
                if (!publish(message)) {
                    break;
                }
                published++;
            }
            if (published > 0) {
                log.info("Outbox: published {} events left by another replica", published);
            }
        }
        return published;
    }

    @org.springframework.beans.factory.annotation.Value("${aisafe.outbox.orphan-after:PT30S}")
    public void setOrphanAfter(Duration orphanAfter) {
        this.orphanAfter = orphanAfter;
    }

    private boolean publish(OutboxMessage message) {
        try {
            rabbitTemplate.send(message.getExchangeName(), message.getRoutingKey(), toAmqp(message));
            update(message.getSequenceNumber(), true, null);
            if (brokerDown) {
                brokerDown = false;
                log.info("RabbitMQ is back, sending the events kept in the outbox");
            }
            log.info("Outbox: published {} [{}]", message.getRoutingKey(), message.getMessageId());
            return true;
        } catch (AmqpException e) {
            update(message.getSequenceNumber(), false, e.getMessage());
            if (!brokerDown) {
                brokerDown = true;
                log.warn("RabbitMQ unavailable, events stay in the outbox and will be retried: {}", e.getMessage());
            }
            return false;
        }
    }

    private void update(Long sequenceNumber, boolean published, String error) {
        transactions.executeWithoutResult(status -> outbox.findById(sequenceNumber).ifPresent(entity -> {
            if (published) {
                entity.markPublished();
            } else {
                entity.markFailed(error);
            }
        }));
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    public void purgePublished() {
        Integer removed = transactions.execute(status -> outbox.deletePublishedBefore(Instant.now().minus(KEEP_PUBLISHED)));
        if (removed != null && removed > 0) {
            log.info("Outbox: removed {} published messages", removed);
        }
    }

    private Message toAmqp(OutboxMessage message) {
        return MessageBuilder.withBody(message.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(message.getMessageId())
                .setType(message.getMessageType())
                .setAppId("aircraft-maintenance-service")
                .setTimestamp(Date.from(message.getCreatedAt()))
                .setHeader("__TypeId__", message.getMessageType())
                .setHeader(RabbitMQConfig.HEADER_SOURCE_INSTANCE, instanceId)
                .build();
    }
}
