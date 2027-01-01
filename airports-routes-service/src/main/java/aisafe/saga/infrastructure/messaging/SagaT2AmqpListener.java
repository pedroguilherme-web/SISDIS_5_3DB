package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SagaT2Service;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Command;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Compensation;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Response;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true")
public class SagaT2AmqpListener {

    private final SagaT2Service service;
    private final ObjectMapper objectMapper;
    private final RabbitTemplate rabbitTemplate;
    private final String responseExchange;
    private final String responseRoutingKey;

    public SagaT2AmqpListener(SagaT2Service service,
                              ObjectMapper objectMapper,
                              RabbitTemplate rabbitTemplate,
                              @Value("${aisafe.messaging.saga.exchange:aisafe.saga}") String responseExchange,
                              @Value("${aisafe.messaging.saga.t2-response-routing-key:saga.t2.response}") String responseRoutingKey) {
        this.service = service;
        this.objectMapper = objectMapper;
        this.rabbitTemplate = rabbitTemplate;
        this.responseExchange = responseExchange;
        this.responseRoutingKey = responseRoutingKey;
    }

    @RabbitListener(queues = "${aisafe.messaging.saga.t2-command-queue:aisafe.saga.t2.airports-routes}")
    public void onCommand(Message message) throws Exception {
        try {
            T2Command command = objectMapper.readValue(message.getBody(), T2Command.class);
            String traceId = extractTraceId(message);
            MDC.put("traceId", traceId);
            MDC.put("sagaId", command.sagaId() == null ? "" : command.sagaId());

            T2Response response = service.process(command, traceId);
            rabbitTemplate.convertAndSend(responseExchange, responseRoutingKey, toJson(response), outgoing -> {
                outgoing.getMessageProperties().setHeader("traceparent", buildTraceParent(traceId));
                outgoing.getMessageProperties().setHeader("x-trace-id", traceId);
                outgoing.getMessageProperties().setHeader("x-saga-id", command.sagaId());
                outgoing.getMessageProperties().setCorrelationId(
                        command.messageId() == null ? command.sagaId() : command.messageId());
                return outgoing;
            });
        } finally {
            MDC.clear();
        }
    }

    @RabbitListener(queues = "${aisafe.messaging.saga.t2-compensation-queue:aisafe.saga.t2.airports-routes.compensate}")
    public void onCompensation(Message message) throws Exception {
        try {
            T2Compensation compensation = objectMapper.readValue(message.getBody(), T2Compensation.class);
            String traceId = extractTraceId(message);
            MDC.put("traceId", traceId);
            MDC.put("sagaId", compensation.sagaId() == null ? "" : compensation.sagaId());

            T2Response response = service.compensate(compensation, traceId);
            rabbitTemplate.convertAndSend(responseExchange, responseRoutingKey, toJson(response), outgoing -> {
                outgoing.getMessageProperties().setHeader("traceparent", buildTraceParent(traceId));
                outgoing.getMessageProperties().setHeader("x-trace-id", traceId);
                outgoing.getMessageProperties().setHeader("x-saga-id", compensation.sagaId());
                outgoing.getMessageProperties().setCorrelationId(
                        compensation.correlationId() == null
                                ? compensation.messageId()
                                : compensation.correlationId());
                return outgoing;
            });
        } finally {
            MDC.clear();
        }
    }

    /**
     * The reply is sent as JSON bytes: T2Response is a record (not Serializable), so the default
     * SimpleMessageConverter of convertAndSend cannot write it and the orchestrator never got the answer.
     */
    private Message toJson(T2Response response) throws Exception {
        return org.springframework.amqp.core.MessageBuilder.withBody(objectMapper.writeValueAsBytes(response))
                .setContentType("application/json")
                .build();
    }

    private String extractTraceId(Message message) {
        var properties = message.getMessageProperties();
        Object traceParent = properties.getHeader("traceparent");
        if (traceParent instanceof String value) {
            String[] parts = value.split("-");
            if (parts.length >= 3 && parts[1].length() == 32) {
                return parts[1];
            }
        }

        Object headerTraceId = properties.getHeader("x-trace-id");
        if (headerTraceId != null && !headerTraceId.toString().isBlank()) {
            return headerTraceId.toString();
        }

        if (properties.getCorrelationId() != null && properties.getCorrelationId().length() == 32) {
            return properties.getCorrelationId();
        }
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    private String buildTraceParent(String traceId) {
        String traceId32 = traceId.length() >= 32
                ? traceId.substring(0, 32)
                : String.format("%32s", traceId).replace(' ', '0');
        String spanId16 = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + traceId32 + "-" + spanId16 + "-01";
    }
}
