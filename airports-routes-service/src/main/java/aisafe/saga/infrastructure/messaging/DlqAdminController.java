package aisafe.saga.infrastructure.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/dlq")
@PreAuthorize("hasRole('ADMIN')")
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true")
public class DlqAdminController {

    private final RabbitAdmin rabbitAdmin;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final String dlqName;
    private final String sagaExchange;
    private final String commandRoutingKey;

    public DlqAdminController(RabbitAdmin rabbitAdmin,
                              RabbitTemplate rabbitTemplate,
                              ObjectMapper objectMapper,
                              @Value("${aisafe.messaging.saga.dlq:aisafe.saga.t2.airports-routes.dlq}") String dlqName,
                              @Value("${aisafe.messaging.saga.exchange:aisafe.saga}") String sagaExchange,
                              @Value("${aisafe.messaging.saga.t2-command-routing-key:saga.t2.airports-routes.command}") String commandRoutingKey) {
        this.rabbitAdmin = rabbitAdmin;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.dlqName = dlqName;
        this.sagaExchange = sagaExchange;
        this.commandRoutingKey = commandRoutingKey;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> inspect() {
        var info = rabbitAdmin.getQueueInfo(dlqName);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("queue", dlqName);
        result.put("messageCount", info == null ? 0 : info.getMessageCount());
        result.put("consumerCount", info == null ? 0 : info.getConsumerCount());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/reprocess")
    public ResponseEntity<Map<String, Object>> reprocess(
            @RequestParam(defaultValue = "10") int limit) {
        int processed = 0;
        for (int i = 0; i < Math.max(1, Math.min(limit, 100)); i++) {
            Message message = rabbitTemplate.receive(dlqName);
            if (message == null) break;
            rabbitTemplate.send(sagaExchange, commandRoutingKey, message);
            processed++;
        }
        return ResponseEntity.ok(Map.of("queue", dlqName, "reprocessed", processed));
    }
}
