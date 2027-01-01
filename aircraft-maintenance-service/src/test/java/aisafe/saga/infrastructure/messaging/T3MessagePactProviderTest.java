package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SagaT3Service;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Response;
import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Message contract of the T3 replies sent to the SFO orchestrator (consumer-driven, Pact).
 * The body is the one the real {@link SagaT3AmqpListener} puts on {@code saga.t3.response}.
 */
@Provider("aircraft-maintenance-t3")
@PactFolder("pacts")
class T3MessagePactProviderTest {

    private static final String TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @BeforeEach
    void configure(PactVerificationContext context) {
        context.setTarget(new MessageTestTarget());
    }

    /** Runs the listener with the given reply of the service and returns the JSON it published. */
    private String published(T3Response reply, boolean compensation) {
        SagaT3Service service = mock(SagaT3Service.class);
        when(service.process(any(), anyString())).thenReturn(reply);
        when(service.compensate(any(), anyString())).thenReturn(reply);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        SagaT3AmqpListener listener = new SagaT3AmqpListener(service, rabbit, "aisafe.saga", "saga.t3.response");
        String body = compensation
                ? "{\"messageId\":\"comp-1\",\"correlationId\":\"msg-1\",\"sagaId\":\"saga-1\",\"aircraftRegistration\":\"CS-TKA\"}"
                : "{\"messageId\":\"msg-1\",\"sagaId\":\"" + reply.sagaId() + "\",\"flightDesignator\":\"TP1234-20261229\","
                + "\"aircraftRegistration\":\"CS-TKA\",\"departureDateTime\":\"2026-12-29T08:00:00Z\","
                + "\"arrivalDateTime\":\"2026-12-29T10:00:00Z\",\"requestedBy\":\"planner\"}";
        Message in = MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8)).setHeader("traceparent", TRACE).build();
        if (compensation) {
            listener.onCompensation(in);
        } else {
            listener.onCommand(in);
        }
        ArgumentCaptor<Message> out = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq("aisafe.saga"), eq("saga.t3.response"), out.capture());
        return new String(out.getValue().getBody(), StandardCharsets.UTF_8);
    }

    @PactVerifyProvider("T3 aircraft reserved")
    String reserved() {
        return published(new T3Response("reply-1", "msg-1", "saga-1", "TP1234-20261229",
                "4bf92f3577b34da6a3ce929d0e0e4736", "T3", "COMPLETED", null, null, "CS-TKA",
                "11111111-1111-1111-1111-111111111111",
                OffsetDateTime.parse("2026-12-29T08:00:00Z"), OffsetDateTime.parse("2026-12-29T10:00:00Z")), false);
    }

    @PactVerifyProvider("T3 turnaround rejection")
    String turnaround() {
        return published(new T3Response("reply-2", "msg-2", "saga-2", "TP1234-20261229",
                "4bf92f3577b34da6a3ce929d0e0e4736", "T3", "REJECTED", "TURNAROUND_CONFLICT",
                "Another operation of CS-TKA is less than 35 minutes away", "CS-TKA", null, null, null), false);
    }

    @PactVerifyProvider("T3 compensation done")
    String compensated() {
        return published(new T3Response("reply-3", "comp-1", "saga-1", "TP1234-20261229",
                "4bf92f3577b34da6a3ce929d0e0e4736", "T3", "COMPENSATED", null, null, "CS-TKA",
                "11111111-1111-1111-1111-111111111111", null, null), true);
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyT3Messages(PactVerificationContext context) {
        context.verifyInteraction();
    }
}
