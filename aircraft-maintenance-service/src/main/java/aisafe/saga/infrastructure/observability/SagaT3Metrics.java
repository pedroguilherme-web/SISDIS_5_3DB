package aisafe.saga.infrastructure.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A3 WP2: metrics of step T3 of the SFO Saga, exported to Prometheus.
 * <ul>
 *   <li>{@code aisafe_saga_step_total{step="T3",outcome=...}}: completed, rejected (with reason), compensated</li>
 *   <li>{@code aisafe_saga_step_duration_seconds{step="T3",kind=command|compensation}}: handling time</li>
 *   <li>{@code aisafe_queue_depth{queue=...}}: messages waiting in the saga queues and the dead letter queues</li>
 * </ul>
 * The orchestrator (Flight Operations) counts the Sagas started, completed and compensated; this service
 * counts what its own step did.
 */
@Component
public class SagaT3Metrics {

    private static final Logger log = LoggerFactory.getLogger(SagaT3Metrics.class);

    private final MeterRegistry registry;
    private final ObjectProvider<AmqpAdmin> amqpAdmin;
    private final List<String> queues;
    private final Map<String, AtomicLong> depths = new ConcurrentHashMap<>();

    public SagaT3Metrics(MeterRegistry registry, ObjectProvider<AmqpAdmin> amqpAdmin,
                         @Value("${aisafe.messaging.saga.t3-command-queue:aisafe.saga.t3.aircraft-maintenance}") String commands,
                         @Value("${aisafe.messaging.saga.t3-compensation-queue:aisafe.saga.t3.aircraft-maintenance.compensate}") String compensations,
                         @Value("${aisafe.messaging.saga.t3-dlq:aisafe.saga.t3.aircraft-maintenance.dlq}") String t3Dlq) {
        this.registry = registry;
        this.amqpAdmin = amqpAdmin;
        this.queues = List.of(commands, compensations, t3Dlq, "aisafe.aircraft.projections.dlq");
        for (String queue : queues) {
            AtomicLong depth = new AtomicLong();
            depths.put(queue, depth);
            Gauge.builder("aisafe.queue.depth", depth, AtomicLong::get)
                    .description("Messages waiting in the queue")
                    .tag("queue", queue)
                    .register(registry);
        }
    }

    public void recordOutcome(String status, String reasonCode) {
        Counter.builder("aisafe.saga.step")
                .description("Outcomes of the saga step handled by this service")
                .tag("step", "T3")
                .tag("outcome", status == null ? "UNKNOWN" : status)
                .tag("reason", reasonCode == null ? "none" : reasonCode)
                .register(registry)
                .increment();
    }

    public void recordDuration(String kind, Duration duration) {
        Timer.builder("aisafe.saga.step.duration")
                .description("Time to handle a T3 command or compensation")
                .tag("step", "T3")
                .tag("kind", kind)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry)
                .record(duration);
    }

    /** Reads the queue depth from RabbitMQ every 15 s (a missing broker leaves the last value). */
    @Scheduled(fixedDelayString = "${aisafe.metrics.queue-depth-interval:PT15S}", initialDelayString = "PT10S")
    public void refreshQueueDepths() {
        AmqpAdmin admin = amqpAdmin.getIfAvailable();
        if (admin == null) {
            return;
        }
        for (String queue : queues) {
            try {
                QueueInformation info = admin.getQueueInfo(queue);
                if (info != null) {
                    depths.get(queue).set(info.getMessageCount());
                }
            } catch (RuntimeException e) {
                log.debug("Queue depth of {} not available: {}", queue, e.getMessage());
            }
        }
    }
}
