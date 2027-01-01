package aisafe.saga.application;

import aisafe.saga.domain.FlightDesignator;
import aisafe.saga.domain.FlightOperationStatus;
import aisafe.saga.domain.SfoSagaState;
import aisafe.saga.infrastructure.persistence.FlightOperationJpaEntity;
import aisafe.saga.infrastructure.persistence.FlightOperationRepository;
import aisafe.saga.infrastructure.persistence.SfoSagaJpaEntity;
import aisafe.saga.infrastructure.persistence.SfoSagaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestrator of the SFO Saga ("Schedule Flight Operation").
 *
 * <ol>
 *   <li>T1 (local): create the flight operation PENDING. Compensation: mark it REJECTED.</li>
 *   <li>T2 (Airports &amp; Routes, AMQP): reserve the departure slot, checks rule R2. Compensation: release the slot.</li>
 *   <li>T3 (Aircraft &amp; Maintenance, AMQP): reserve the aircraft (turnaround 35 min, no maintenance). Pivot: after it
 *       the saga only goes forward.</li>
 *   <li>T4 (local): confirm the flight operation SCHEDULED.</li>
 * </ol>
 * A rejection compensates the steps already done in reverse order. The saga state is stored in every step;
 * a command without an answer is sent again by {@link #resendPending()} (the participants are idempotent).
 */
@Service
public class SfoSagaOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(SfoSagaOrchestrator.class);

    public static final String T2_COMMAND = "saga.t2.airports-routes.command";
    public static final String T2_COMPENSATE = "saga.t2.airports-routes.compensate";
    public static final String T3_COMMAND = "saga.t3.aircraft-maintenance.command";
    public static final String T3_COMPENSATE = "saga.t3.aircraft-maintenance.compensate";

    private final SfoSagaRepository sagas;
    private final FlightOperationRepository operations;
    private final SagaCommandSender sender;
    private final AircraftCatalog catalog;
    private final int maxAttempts;
    private final MeterRegistry meters;

    public SfoSagaOrchestrator(SfoSagaRepository sagas, FlightOperationRepository operations, SagaCommandSender sender,
                               AircraftCatalog catalog, @Value("${aisafe.saga.sfo.max-attempts:5}") int maxAttempts,
                               MeterRegistry meters) {
        this.sagas = sagas;
        this.operations = operations;
        this.sender = sender;
        this.catalog = catalog;
        this.maxAttempts = maxAttempts;
        this.meters = meters;
    }

    /** Starts the saga: T1 and the T2 command. A second request for the same flight designator returns the first saga. */
    @Transactional
    public SfoSagaJpaEntity start(StartSfoRequest request, String requestedBy) {
        if (!request.arrivalDateTime().isAfter(request.departureDateTime())) {
            throw new IllegalArgumentException("arrivalDateTime must be after departureDateTime");
        }
        String designator = FlightDesignator.of(request.flightNumber(), request.departureDateTime());
        var existing = sagas.findByFlightDesignator(designator);
        if (existing.isPresent()) {
            return existing.get();
        }
        AircraftCatalog.AircraftInfo aircraft = catalog.find(request.aircraftRegistration())
                .orElseThrow(() -> new IllegalArgumentException("Aircraft " + request.aircraftRegistration() + " not found"));

        Instant now = Instant.now();
        SfoSagaJpaEntity saga = new SfoSagaJpaEntity();
        saga.setSagaId(UUID.randomUUID().toString());
        saga.setFlightDesignator(designator);
        saga.setState(SfoSagaState.STARTED);
        saga.setAircraftModelName(aircraft.modelName());
        saga.setMinimumRunwayLengthMeters(aircraft.minimumRunwayLengthMeters());
        saga.setTraceId(UUID.randomUUID().toString().replace("-", ""));
        saga.setStartedAt(now);

        // T1 - local transaction
        FlightOperationJpaEntity op = new FlightOperationJpaEntity();
        op.setFlightDesignator(designator);
        op.setFlightNumber(request.flightNumber());
        op.setOriginIataCode(request.originIataCode().toUpperCase());
        op.setDestinationIataCode(request.destinationIataCode().toUpperCase());
        op.setAircraftRegistration(request.aircraftRegistration().toUpperCase());
        op.setDepartureDateTime(request.departureDateTime());
        op.setArrivalDateTime(request.arrivalDateTime());
        op.setStatus(FlightOperationStatus.PENDING);
        op.setSagaId(saga.getSagaId());
        op.setRequestedBy(requestedBy);
        op.setCreatedAt(now);
        op.setUpdatedAt(now);
        operations.save(op);
        log.info("SFO {} T1 done: flight operation {} PENDING", saga.getSagaId(), designator);

        sendT2(saga, op);
        Counter.builder("aisafe.saga.started").tag("saga", "SFO").register(meters).increment();
        return sagas.save(saga);
    }

    /** Handles a reply of T2 or T3 (or of the T2 compensation). Duplicate or late replies are ignored. */
    @Transactional
    public void onReply(JsonNode reply) {
        String sagaId = reply.path("sagaId").asText(null);
        String correlationId = reply.path("correlationId").asText(null);
        String step = reply.path("step").asText("");
        String status = reply.path("status").asText("");
        SfoSagaJpaEntity saga = sagaId == null ? null : sagas.findById(sagaId).orElse(null);
        if (saga == null) {
            log.warn("Reply for unknown saga {} ignored", sagaId);
            return;
        }
        if (!expected(saga, step, status, correlationId)) {
            log.info("SFO {} duplicate or late reply of {} ({}) ignored", sagaId, step, status);
            return;
        }
        FlightOperationJpaEntity op = operations.findById(saga.getFlightDesignator()).orElseThrow();
        switch (saga.getState()) {
            case AWAITING_T2 -> {
                if ("COMPLETED".equals(status)) {
                    log.info("SFO {} T2 completed: departure slot reserved", sagaId);
                    sendT3(saga, op);
                } else {
                    reject(saga, op, "T2", reply);
                }
            }
            case AWAITING_T3 -> {
                if ("COMPLETED".equals(status)) {
                    saga.setReservationId(reply.path("reservationId").asText(null));
                    confirm(saga, op);
                } else {
                    saga.setFailedStep("T3");
                    saga.setReasonCode(reply.path("reasonCode").asText(null));
                    saga.setReason(reply.path("reason").asText(null));
                    log.info("SFO {} T3 rejected ({}): compensating T2", sagaId, saga.getReasonCode());
                    sendT2Compensation(saga, op);
                }
            }
            case COMPENSATING_T2 -> {
                log.info("SFO {} T2 compensated ({}): compensating T1", sagaId, status);
                compensateT1(saga, op);
            }
            default -> log.warn("SFO {} reply in state {} ignored", sagaId, saga.getState());
        }
        sagas.save(saga);
    }

    /** Only the answer to the command the saga is waiting for is accepted (duplicates and late answers are not). */
    private static boolean expected(SfoSagaJpaEntity saga, String step, String status, String correlationId) {
        if (correlationId == null) {
            return false;
        }
        return switch (saga.getState()) {
            case AWAITING_T2 -> "T2".equals(step) && correlationId.equals(saga.getPendingMessageId());
            case AWAITING_T3 -> "T3".equals(step) && correlationId.equals(saga.getPendingMessageId());
            // Airports & Routes answers a compensation with the messageId of the T2 command as correlationId
            case COMPENSATING_T2 -> "T2".equals(step) && "COMPENSATED".equals(status)
                    && (correlationId.equals(saga.getPendingMessageId()) || correlationId.equals("t2-" + saga.getSagaId()));
            default -> false;
        };
    }

    /** Sends again the commands still waiting for an answer after 15 s (lost message, participant restarted). */
    @Transactional
    public int resendPending() {
        List<SfoSagaJpaEntity> waiting = sagas.findTop50ByStateInAndPendingSentAtBefore(
                List.of(SfoSagaState.AWAITING_T2, SfoSagaState.AWAITING_T3, SfoSagaState.COMPENSATING_T2),
                Instant.now().minusSeconds(15));
        for (SfoSagaJpaEntity saga : waiting) {
            FlightOperationJpaEntity op = operations.findById(saga.getFlightDesignator()).orElseThrow();
            if (saga.getAttempts() >= maxAttempts && saga.getState() == SfoSagaState.AWAITING_T2) {
                saga.setReasonCode("T2_TIMEOUT");
                saga.setReason("Airports & Routes did not answer after " + maxAttempts + " attempts");
                saga.setFailedStep("T2");
                // the slot may have been reserved: release it (idempotent) before rejecting
                sendT2Compensation(saga, op);
            } else if (saga.getAttempts() >= maxAttempts && saga.getState() == SfoSagaState.AWAITING_T3) {
                saga.setReasonCode("T3_TIMEOUT");
                saga.setReason("Aircraft & Maintenance did not answer after " + maxAttempts + " attempts");
                saga.setFailedStep("T3");
                // the aircraft may have been reserved: release it (idempotent), then the slot
                Map<String, Object> c3 = new LinkedHashMap<>();
                c3.put("messageId", "c3-" + saga.getSagaId());
                c3.put("correlationId", saga.getPendingMessageId());
                c3.put("sagaId", saga.getSagaId());
                c3.put("flightDesignator", op.getFlightDesignator());
                c3.put("aircraftRegistration", op.getAircraftRegistration());
                publish(T3_COMPENSATE, c3, saga);
                sendT2Compensation(saga, op);
            } else {
                log.info("SFO {} resending {} (attempt {})", saga.getSagaId(), saga.getState(), saga.getAttempts() + 1);
                resend(saga, op);
            }
            sagas.save(saga);
        }
        return waiting.size();
    }

    private void resend(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        String messageId = saga.getPendingMessageId();
        switch (saga.getState()) {
            case AWAITING_T2 -> publish(T2_COMMAND, t2Command(saga, op, messageId), saga);
            case AWAITING_T3 -> publish(T3_COMMAND, t3Command(saga, op, messageId), saga);
            case COMPENSATING_T2 -> publish(T2_COMPENSATE, t2Compensation(saga, op, messageId), saga);
            default -> { }
        }
        saga.setAttempts(saga.getAttempts() + 1);
        saga.setPendingSentAt(Instant.now());
    }

    private void sendT2(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        String messageId = "t2-" + saga.getSagaId();
        saga.setState(SfoSagaState.AWAITING_T2);
        pending(saga, messageId);
        publish(T2_COMMAND, t2Command(saga, op, messageId), saga);
    }

    private void sendT3(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        String messageId = "t3-" + saga.getSagaId();
        saga.setState(SfoSagaState.AWAITING_T3);
        pending(saga, messageId);
        publish(T3_COMMAND, t3Command(saga, op, messageId), saga);
    }

    private void sendT2Compensation(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        String messageId = "c2-" + saga.getSagaId();
        saga.setState(SfoSagaState.COMPENSATING_T2);
        pending(saga, messageId);
        publish(T2_COMPENSATE, t2Compensation(saga, op, messageId), saga);
    }

    private void pending(SfoSagaJpaEntity saga, String messageId) {
        saga.setPendingMessageId(messageId);
        saga.setPendingSentAt(Instant.now());
        saga.setAttempts(1);
    }

    /** T4 - local transaction: the flight operation is scheduled. */
    private void confirm(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        op.setStatus(FlightOperationStatus.SCHEDULED);
        op.setUpdatedAt(Instant.now());
        operations.save(op);
        finish(saga, SfoSagaState.COMPLETED);
        log.info("SFO {} T4 done: flight operation {} SCHEDULED", saga.getSagaId(), op.getFlightDesignator());
    }

    /** T2 rejected: only T1 to compensate. */
    private void reject(SfoSagaJpaEntity saga, FlightOperationJpaEntity op, String step, JsonNode reply) {
        saga.setFailedStep(step);
        saga.setReasonCode(reply.path("reasonCode").asText(null));
        saga.setReason(reply.path("reason").asText(null));
        log.info("SFO {} {} rejected ({}): compensating T1", saga.getSagaId(), step, saga.getReasonCode());
        compensateT1(saga, op);
    }

    /** Compensation of T1: the flight operation becomes REJECTED. */
    private void compensateT1(SfoSagaJpaEntity saga, FlightOperationJpaEntity op) {
        op.setStatus(FlightOperationStatus.REJECTED);
        op.setUpdatedAt(Instant.now());
        operations.save(op);
        finish(saga, SfoSagaState.REJECTED);
    }

    private void finish(SfoSagaJpaEntity saga, SfoSagaState state) {
        saga.setState(state);
        saga.setPendingMessageId(null);
        saga.setPendingSentAt(null);
        saga.setFinishedAt(Instant.now());
        // WP2 saga metrics: completed / compensated (every rejection compensates at least T1) and duration
        String outcome = state == SfoSagaState.COMPLETED ? "completed" : "compensated";
        Counter.builder("aisafe.saga." + outcome).tag("saga", "SFO")
                .tag("step", saga.getFailedStep() == null ? "none" : saga.getFailedStep())
                .register(meters).increment();
        if (saga.getStartedAt() != null) {
            Timer.builder("aisafe.saga.duration").tag("saga", "SFO").tag("outcome", outcome)
                    .publishPercentiles(0.5, 0.95, 0.99).register(meters)
                    .record(Duration.between(saga.getStartedAt(), saga.getFinishedAt()));
        }
    }

    Map<String, Object> t2Command(SfoSagaJpaEntity saga, FlightOperationJpaEntity op, String messageId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageId", messageId);
        m.put("sagaId", saga.getSagaId());
        m.put("flightDesignator", op.getFlightDesignator());
        m.put("operationId", op.getFlightDesignator());
        m.put("originIataCode", op.getOriginIataCode());
        m.put("destinationIataCode", op.getDestinationIataCode());
        m.put("aircraftModelName", saga.getAircraftModelName());
        m.put("minimumRunwayLengthMeters", saga.getMinimumRunwayLengthMeters());
        m.put("departureDateTime", op.getDepartureDateTime().toString());
        return m;
    }

    Map<String, Object> t2Compensation(SfoSagaJpaEntity saga, FlightOperationJpaEntity op, String messageId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageId", messageId);
        m.put("correlationId", "t2-" + saga.getSagaId());
        m.put("sagaId", saga.getSagaId());
        m.put("flightDesignator", op.getFlightDesignator());
        m.put("originIataCode", op.getOriginIataCode());
        m.put("departureDateTime", op.getDepartureDateTime().toString());
        return m;
    }

    Map<String, Object> t3Command(SfoSagaJpaEntity saga, FlightOperationJpaEntity op, String messageId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageId", messageId);
        m.put("sagaId", saga.getSagaId());
        m.put("flightDesignator", op.getFlightDesignator());
        m.put("operationId", op.getFlightDesignator());
        m.put("aircraftRegistration", op.getAircraftRegistration());
        m.put("departureDateTime", op.getDepartureDateTime().toString());
        m.put("arrivalDateTime", op.getArrivalDateTime().toString());
        m.put("requestedBy", op.getRequestedBy());
        return m;
    }

    /** Commands are sent only after the state is committed, so a reply never finds an old state. */
    private void publish(String routingKey, Map<String, Object> body, SfoSagaJpaEntity saga) {
        String sagaId = saga.getSagaId();
        String traceId = saga.getTraceId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sender.send(routingKey, body, sagaId, traceId);
                }
            });
        } else {
            sender.send(routingKey, body, sagaId, traceId);
        }
    }
}
