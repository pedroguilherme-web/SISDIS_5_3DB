package aisafe.saga.infrastructure.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SagaT3MetricsTest {

    @Test
    void countsOutcomesDurationsAndQueueDepth() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AmqpAdmin admin = mock(AmqpAdmin.class);
        when(admin.getQueueInfo(anyString())).thenReturn(new QueueInformation("q", 7, 1));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("amqpAdmin", admin);
        SagaT3Metrics metrics = new SagaT3Metrics(registry, beans.getBeanProvider(AmqpAdmin.class),
                "commands", "compensations", "dlq");

        metrics.recordOutcome("COMPLETED", null);
        metrics.recordOutcome("REJECTED", "TURNAROUND_CONFLICT");
        metrics.recordOutcome("REJECTED", "TURNAROUND_CONFLICT");
        metrics.recordDuration("command", Duration.ofMillis(40));
        metrics.refreshQueueDepths();

        assertEquals(2.0, registry.get("aisafe.saga.step").tag("reason", "TURNAROUND_CONFLICT").counter().count());
        assertEquals(1.0, registry.get("aisafe.saga.step").tag("outcome", "COMPLETED").counter().count());
        assertEquals(1, registry.get("aisafe.saga.step.duration").timer().count());
        assertEquals(7.0, registry.get("aisafe.queue.depth").tag("queue", "dlq").gauge().value());
    }
}
