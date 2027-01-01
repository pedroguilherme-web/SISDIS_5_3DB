package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SfoSagaOrchestrator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** Replies of T2 and T3 (saga.t2.response, saga.t3.response) go to the orchestrator. */
@Component
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class SfoReplyListener {

    private final SfoSagaOrchestrator orchestrator;
    private final ObjectMapper json = new ObjectMapper();

    public SfoReplyListener(SfoSagaOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @RabbitListener(queues = "${aisafe.saga.sfo.reply-queue:aisafe.saga.sfo.replies}")
    public void onReply(Message message) {
        JsonNode reply;
        try {
            reply = json.readTree(message.getBody());
        } catch (IOException e) {
            throw new AmqpRejectAndDontRequeueException("Malformed saga reply", e);
        }
        try {
            MDC.put("sagaId", reply.path("sagaId").asText(""));
            MDC.put("traceId", reply.path("traceId").asText(""));
            orchestrator.onReply(reply);
        } finally {
            MDC.remove("sagaId");
            MDC.remove("traceId");
        }
    }
}
