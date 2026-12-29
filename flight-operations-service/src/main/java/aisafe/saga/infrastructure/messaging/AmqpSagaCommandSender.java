package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SagaCommandSender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Publishes the saga commands as JSON on aisafe.saga, with the trace context (traceparent) and the saga id. */
@Component
public class AmqpSagaCommandSender implements SagaCommandSender {

    private final RabbitTemplate rabbitTemplate;
    private final String exchange;
    private final ObjectMapper json = new ObjectMapper();

    public AmqpSagaCommandSender(RabbitTemplate rabbitTemplate,
                                 @Value("${aisafe.saga.sfo.exchange:aisafe.saga}") String exchange) {
        this.rabbitTemplate = rabbitTemplate;
        this.exchange = exchange;
    }

    @Override
    public void send(String routingKey, Map<String, Object> body, String sagaId, String traceId) {
        try {
            Message message = MessageBuilder.withBody(json.writeValueAsBytes(body))
                    .setContentType("application/json")
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setMessageId(String.valueOf(body.get("messageId")))
                    .setHeader("traceparent", "00-" + traceId + "-" + traceId.substring(0, 16) + "-01")
                    .setHeader("x-trace-id", traceId)
                    .setHeader("x-saga-id", sagaId)
                    .build();
            rabbitTemplate.send(exchange, routingKey, message);
        } catch (Exception e) {
            // the saga state is stored: the scheduler sends the command again
            org.slf4j.LoggerFactory.getLogger(AmqpSagaCommandSender.class)
                    .warn("SFO {} could not publish {}: {} (will be resent)", sagaId, routingKey, e.getMessage());
        }
    }
}
