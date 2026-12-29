package aisafe.saga.application;

import java.util.Map;

/** Sends a saga command to a participant through the broker (exchange aisafe.saga). */
public interface SagaCommandSender {

    void send(String routingKey, Map<String, Object> body, String sagaId, String traceId);
}
