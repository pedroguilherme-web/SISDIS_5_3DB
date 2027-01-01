package aisafe.shared.infrastructure.messaging.outbox;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OutboxRelayOrphansTest {

    @Test
    void publishesTheEventsLeftByAReplicaThatStopped() {
        OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
        OutboxMessage orphan = new OutboxMessage("m-1", "aisafe.exchange", "aircraft.updated", "AircraftUpdatedEvent",
                "{}", "aircraft-maintenance-2");
        when(repo.findTop100BySourceInstanceAndPublishedAtIsNullOrderBySequenceNumberAsc("aircraft-maintenance-0"))
                .thenReturn(List.of());
        when(repo.findTop100BySourceInstanceNotAndPublishedAtIsNullAndCreatedAtBeforeOrderBySequenceNumberAsc(
                eq("aircraft-maintenance-0"), any())).thenReturn(List.of(orphan));
        when(repo.findById(any())).thenReturn(Optional.of(orphan));
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        RabbitTemplate rabbit = mock(RabbitTemplate.class);

        OutboxRelay relay = new OutboxRelay(repo, rabbit, tx, "aircraft-maintenance-0");
        relay.setOrphanAfter(Duration.ofSeconds(30));

        assertEquals(1, relay.publishPending());
        verify(rabbit).send(eq("aisafe.exchange"), eq("aircraft.updated"), any(Message.class));
    }
}
