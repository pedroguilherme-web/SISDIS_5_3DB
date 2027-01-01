package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SagaT3Service;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Command;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Compensation;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Response;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

/**
 * Receives the T3 commands and compensations of the SFO orchestrator and sends the replies to
 * {@code saga.t3.response}. Trace context ({@code traceparent}, {@code x-trace-id}) and the saga id
 * are propagated in the AMQP headers and put in the log context.
 */
@Component
public class SagaT3AmqpListener {

    private static final Logger log = LoggerFactory.getLogger(SagaT3AmqpListener.class);

    private final SagaT3Service service;
    private final RabbitTemplate rabbitTemplate;
    private final String exchange;
    private final String responseRoutingKey;
    private aisafe.saga.infrastructure.observability.SagaT3Metrics metrics;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public SagaT3AmqpListener(SagaT3Service service,
                              RabbitTemplate rabbitTemplate,
                              @Value("${aisafe.messaging.saga.exchange:aisafe.saga}") String exchange,
                              @Value("${aisafe.messaging.saga.t3-response-routing-key:saga.t3.response}") String responseRoutingKey) {
        this.service = service;
        this.rabbitTemplate = rabbitTemplate;
        this.exchange = exchange;
        this.responseRoutingKey = responseRoutingKey;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMetrics(aisafe.saga.infrastructure.observability.SagaT3Metrics metrics) {
        this.metrics = metrics;
    }

    @RabbitListener(queues = "${aisafe.messaging.saga.t3-command-queue:aisafe.saga.t3.aircraft-maintenance}")
    public void onCommand(Message message) {
        T3Command command = read(message, T3Command.class);
        String traceId = traceId(message);
        try {
            MDC.put("traceId", traceId);
            MDC.put("sagaId", command.sagaId() == null ? "" : command.sagaId());
            long start = System.nanoTime();
            T3Response response = processSafely(() -> service.process(command, traceId));
            measure("command", start, response);
            reply(response, command.sagaId(), command.messageId(), traceId);
        } finally {
            MDC.clear();
        }
    }

    @RabbitListener(queues = "${aisafe.messaging.saga.t3-compensation-queue:aisafe.saga.t3.aircraft-maintenance.compensate}")
    public void onCompensation(Message message) {
        T3Compensation compensation = read(message, T3Compensation.class);
        String traceId = traceId(message);
        try {
            MDC.put("traceId", traceId);
            MDC.put("sagaId", compensation.sagaId() == null ? "" : compensation.sagaId());
            long start = System.nanoTime();
            T3Response response = processSafely(() -> service.compensate(compensation, traceId));
            measure("compensation", start, response);
            reply(response, compensation.sagaId(),
                    compensation.correlationId() == null ? compensation.messageId() : compensation.correlationId(), traceId);
        } finally {
            MDC.clear();
        }
    }

    private void measure(String kind, long start, T3Response response) {
        if (metrics != null) {
            metrics.recordDuration(kind, java.time.Duration.ofNanos(System.nanoTime() - start));
            metrics.recordOutcome(response.status(), response.reasonCode());
        }
    }

    /** Invalid messages are not retried: they go straight to the dead letter queue. */
    private T3Response processSafely(java.util.function.Supplier<T3Response> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException ex) {
            throw new AmqpRejectAndDontRequeueException("Invalid T3 message: " + ex.getMessage(), ex);
        }
    }

    private void reply(T3Response response, String sagaId, String correlationId, String traceId) {
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise the T3 reply", e);
        }
        Message out = MessageBuilder.withBody(body)
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(response.messageId())
                .setCorrelationId(correlationId == null ? sagaId : correlationId)
                .setAppId("aircraft-maintenance-service")
                .setHeader("traceparent", traceParent(traceId))
                .setHeader("x-trace-id", traceId)
                .setHeader("x-saga-id", sagaId)
                .build();
        rabbitTemplate.send(exchange, responseRoutingKey, out);
        log.info("T3 reply {} sent for saga {}", response.status(), sagaId);
    }

    private <T> T read(Message message, Class<T> type) {
        try {
            return objectMapper.readValue(message.getBody(), type);
        } catch (IOException e) {
            throw new AmqpRejectAndDontRequeueException("Malformed " + type.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    /** W3C traceparent first, then x-trace-id, otherwise a new id. */
    private static String traceId(Message message) {
        MessageProperties p = message.getMessageProperties();
        Object traceParent = p.getHeader("traceparent");
        if (traceParent instanceof String value) {
            String[] parts = value.split("-");
            if (parts.length >= 3 && parts[1].length() == 32) {
                return parts[1];
            }
        }
        Object header = p.getHeader("x-trace-id");
        if (header != null && !header.toString().isBlank()) {
            return header.toString();
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String traceParent(String traceId) {
        String id = traceId.length() >= 32 ? traceId.substring(0, 32) : String.format("%32s", traceId).replace(' ', '0');
        String span = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return "00-" + id + "-" + span + "-01";
    }
}
