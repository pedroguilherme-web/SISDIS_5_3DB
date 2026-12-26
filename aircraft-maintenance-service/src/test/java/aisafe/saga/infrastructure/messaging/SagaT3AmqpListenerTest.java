package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SagaT3Service;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("SagaT3AmqpListener Tests")
class SagaT3AmqpListenerTest {

    private SagaT3Service service;
    private RabbitTemplate rabbitTemplate;
    private SagaT3AmqpListener listener;

    @BeforeEach
    void setUp() {
        service = mock(SagaT3Service.class);
        rabbitTemplate = mock(RabbitTemplate.class);
        listener = new SagaT3AmqpListener(service, rabbitTemplate, "aisafe.saga", "saga.t3.response");
    }

    private static Message message(String json, String traceparent) {
        MessageProperties props = new MessageProperties();
        if (traceparent != null) {
            props.setHeader("traceparent", traceparent);
        }
        return new Message(json.getBytes(StandardCharsets.UTF_8), props);
    }

    @Test
    @DisplayName("Answers a command on saga.t3.response keeping the trace id and the saga id")
    void repliesToCommand() {
        when(service.process(any(), eq("4bf92f3577b34da6a3ce929d0e0e4736"))).thenReturn(new T3Response(
                "r1", "m1", "saga-1", "TP1234-20261229", "4bf92f3577b34da6a3ce929d0e0e4736", "T3", "COMPLETED",
                null, null, "CS-TKA", "res-1", null, null));

        listener.onCommand(message("{\"messageId\":\"m1\",\"sagaId\":\"saga-1\",\"aircraftRegistration\":\"CS-TKA\","
                        + "\"departureDateTime\":\"2026-12-29T10:15:00Z\",\"arrivalDateTime\":\"2026-12-29T11:15:00Z\"}",
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("aisafe.saga"), eq("saga.t3.response"), sent.capture());
        Message out = sent.getValue();
        assertEquals("m1", out.getMessageProperties().getCorrelationId());
        assertEquals("saga-1", out.getMessageProperties().getHeader("x-saga-id"));
        assertTrue(out.getMessageProperties().getHeader("traceparent").toString().contains("4bf92f3577b34da6a3ce929d0e0e4736"));
        assertTrue(new String(out.getBody(), StandardCharsets.UTF_8).contains("\"status\":\"COMPLETED\""));
    }

    @Test
    @DisplayName("Sends a malformed command to the dead letter queue without retrying")
    void rejectsMalformedCommand() {
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.onCommand(message("not json", null)));
        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    @DisplayName("Sends a command that fails validation to the dead letter queue")
    void rejectsInvalidCommand() {
        when(service.process(any(), any())).thenThrow(new IllegalArgumentException("missing fields"));

        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.onCommand(message("{\"messageId\":\"m1\"}", null)));
    }

    @Test
    @DisplayName("Answers a compensation with the correlation id of the original command")
    void repliesToCompensation() {
        when(service.compensate(any(), any())).thenReturn(new T3Response(
                "r2", "m1", "saga-1", "TP1234-20261229", "t", "T3", "COMPENSATED", null, null, "CS-TKA", "res-1", null, null));

        listener.onCompensation(message("{\"messageId\":\"c1\",\"correlationId\":\"m1\",\"sagaId\":\"saga-1\"}", null));

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("aisafe.saga"), eq("saga.t3.response"), sent.capture());
        assertEquals("m1", sent.getValue().getMessageProperties().getCorrelationId());
    }
}
