package aisafe.saga.infrastructure.messaging;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Inspect and reprocess the dead letter queues of this service (WP3). Reprocessing sends each message
 * back to the exchange and routing key it was first published with (from the {@code x-death} header).
 */
@RestController
@RequestMapping("/api/admin/dlq")
public class DlqAdminController {

    private final AmqpAdmin rabbitAdmin;
    private final RabbitTemplate rabbitTemplate;
    private final List<String> queues;

    public DlqAdminController(AmqpAdmin rabbitAdmin, RabbitTemplate rabbitTemplate,
                              @Value("${aisafe.messaging.saga.t3-dlq:aisafe.saga.t3.aircraft-maintenance.dlq}") String sagaDlq) {
        this.rabbitAdmin = rabbitAdmin;
        this.rabbitTemplate = rabbitTemplate;
        this.queues = List.of(sagaDlq, aisafe.shared.infrastructure.messaging.RabbitMQConfig.DEAD_LETTER_QUEUE);
    }

    /** Number of messages waiting in each dead letter queue. */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> inspect() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String queue : queues) {
            var info = rabbitAdmin.getQueueInfo(queue);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("queue", queue);
            entry.put("messageCount", info == null ? 0 : info.getMessageCount());
            result.add(entry);
        }
        return ResponseEntity.ok(result);
    }

    /** Moves up to {@code limit} messages from the DLQ back to where they were first published. */
    @PostMapping("/{queue}/reprocess")
    public ResponseEntity<Map<String, Object>> reprocess(@PathVariable String queue,
                                                         @RequestParam(defaultValue = "10") int limit) {
        if (!queues.contains(queue)) {
            throw new IllegalArgumentException("Unknown dead letter queue: " + queue);
        }
        int reprocessed = 0;
        for (int i = 0; i < Math.max(1, Math.min(limit, 100)); i++) {
            Message message = rabbitTemplate.receive(queue);
            if (message == null) {
                break;
            }
            String[] target = originalTarget(message);
            rabbitTemplate.send(target[0], target[1], message);
            reprocessed++;
        }
        return ResponseEntity.ok(Map.of("queue", queue, "reprocessed", reprocessed));
    }

    @SuppressWarnings("unchecked")
    private static String[] originalTarget(Message message) {
        Object xDeath = message.getMessageProperties().getHeaders().get("x-death");
        if (xDeath instanceof List<?> deaths && !deaths.isEmpty() && deaths.getLast() instanceof Map<?, ?> first) {
            Object exchange = first.get("exchange");
            Object keys = first.get("routing-keys");
            String key = keys instanceof List<?> list && !list.isEmpty() ? String.valueOf(list.getFirst()) : "";
            return new String[]{exchange == null ? "" : exchange.toString(), key};
        }
        String receivedKey = message.getMessageProperties().getReceivedRoutingKey();
        return new String[]{message.getMessageProperties().getReceivedExchange(), receivedKey == null ? "" : receivedKey};
    }
}
