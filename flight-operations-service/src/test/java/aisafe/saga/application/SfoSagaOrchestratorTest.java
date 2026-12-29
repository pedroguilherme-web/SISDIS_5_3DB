package aisafe.saga.application;

import aisafe.saga.domain.FlightOperationStatus;
import aisafe.saga.domain.SfoSagaState;
import aisafe.saga.infrastructure.persistence.FlightOperationJpaEntity;
import aisafe.saga.infrastructure.persistence.FlightOperationRepository;
import aisafe.saga.infrastructure.persistence.SfoSagaJpaEntity;
import aisafe.saga.infrastructure.persistence.SfoSagaRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SFO Saga orchestrator")
class SfoSagaOrchestratorTest {

    private final Map<String, SfoSagaJpaEntity> sagaStore = new HashMap<>();
    private final Map<String, FlightOperationJpaEntity> opStore = new HashMap<>();
    private final List<String[]> sent = new ArrayList<>();
    private final List<Map<String, Object>> bodies = new ArrayList<>();
    private SfoSagaOrchestrator orchestrator;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @BeforeEach
    void setUp() {
        SfoSagaRepository sagas = mock(SfoSagaRepository.class);
        when(sagas.save(any())).thenAnswer(i -> { SfoSagaJpaEntity s = i.getArgument(0); sagaStore.put(s.getSagaId(), s); return s; });
        when(sagas.findById(anyString())).thenAnswer(i -> Optional.ofNullable(sagaStore.get(i.<String>getArgument(0))));
        when(sagas.findByFlightDesignator(anyString())).thenAnswer(i -> sagaStore.values().stream()
                .filter(s -> s.getFlightDesignator().equals(i.getArgument(0))).findFirst());
        when(sagas.findTop50ByStateInAndPendingSentAtBefore(any(), any())).thenAnswer(i -> {
            Collection<SfoSagaState> states = i.getArgument(0);
            Instant before = i.getArgument(1);
            return sagaStore.values().stream().filter(s -> states.contains(s.getState())
                    && s.getPendingSentAt() != null && s.getPendingSentAt().isBefore(before)).toList();
        });
        FlightOperationRepository ops = mock(FlightOperationRepository.class);
        when(ops.save(any())).thenAnswer(i -> { FlightOperationJpaEntity o = i.getArgument(0); opStore.put(o.getFlightDesignator(), o); return o; });
        when(ops.findById(anyString())).thenAnswer(i -> Optional.ofNullable(opStore.get(i.<String>getArgument(0))));
        AircraftCatalog catalog = reg -> "CS-XXX".equals(reg) ? Optional.empty()
                : Optional.of(new AircraftCatalog.AircraftInfo(reg, "AVAILABLE", "Airbus A320neo", 1950));
        SagaCommandSender sender = (key, body, sagaId, traceId) -> { sent.add(new String[]{key, sagaId}); bodies.add(body); };
        orchestrator = new SfoSagaOrchestrator(sagas, ops, sender, catalog, 3, meters);
    }

    private SfoSagaJpaEntity start() {
        return orchestrator.start(new StartSfoRequest("TP1234", "OPO", "LIS", "CS-TKA",
                OffsetDateTime.parse("2030-05-10T08:00:00Z"), OffsetDateTime.parse("2030-05-10T09:00:00Z")), "planner1");
    }

    private JsonNode reply(String sagaId, String step, String status, String correlationId, String reasonCode) {
        Map<String, Object> r = new HashMap<>();
        r.put("sagaId", sagaId); r.put("step", step); r.put("status", status);
        r.put("correlationId", correlationId); r.put("reasonCode", reasonCode); r.put("reservationId", "res-1");
        return new ObjectMapper().valueToTree(r);
    }

    @Test
    @DisplayName("Success: T1 -> T2 -> T3 -> T4 SCHEDULED")
    void successPath() {
        SfoSagaJpaEntity saga = start();
        assertEquals("TP1234-20300510", saga.getFlightDesignator());
        assertEquals(SfoSagaState.AWAITING_T2, saga.getState());
        assertEquals(FlightOperationStatus.PENDING, opStore.get("TP1234-20300510").getStatus());
        assertEquals(SfoSagaOrchestrator.T2_COMMAND, sent.get(0)[0]);
        assertEquals(1950, bodies.get(0).get("minimumRunwayLengthMeters"));

        orchestrator.onReply(reply(saga.getSagaId(), "T2", "COMPLETED", "t2-" + saga.getSagaId(), null));
        assertEquals(SfoSagaOrchestrator.T3_COMMAND, sent.get(1)[0]);
        orchestrator.onReply(reply(saga.getSagaId(), "T3", "COMPLETED", "t3-" + saga.getSagaId(), null));

        assertEquals(SfoSagaState.COMPLETED, sagaStore.get(saga.getSagaId()).getState());
        assertEquals(FlightOperationStatus.SCHEDULED, opStore.get("TP1234-20300510").getStatus());
        assertEquals("res-1", sagaStore.get(saga.getSagaId()).getReservationId());
        assertEquals(1.0, meters.counter("aisafe.saga.started", "saga", "SFO").count());
        assertEquals(1.0, meters.counter("aisafe.saga.completed", "saga", "SFO", "step", "none").count());
        assertEquals(1L, meters.timer("aisafe.saga.duration", "saga", "SFO", "outcome", "completed").count());
    }

    @Test
    @DisplayName("T2 rejected (rule R2): T1 compensated, nothing else sent")
    void t2Rejected() {
        SfoSagaJpaEntity saga = start();
        orchestrator.onReply(reply(saga.getSagaId(), "T2", "REJECTED", "t2-" + saga.getSagaId(), "RUNWAY_TOO_SHORT"));

        assertEquals(SfoSagaState.REJECTED, sagaStore.get(saga.getSagaId()).getState());
        assertEquals("RUNWAY_TOO_SHORT", sagaStore.get(saga.getSagaId()).getReasonCode());
        assertEquals(FlightOperationStatus.REJECTED, opStore.get(saga.getFlightDesignator()).getStatus());
        assertEquals(1, sent.size());
        assertEquals(1.0, meters.counter("aisafe.saga.compensated", "saga", "SFO", "step", "T2").count());
    }

    @Test
    @DisplayName("T3 rejected (turnaround): T2 compensated, then T1")
    void t3RejectedCompensatesT2() {
        SfoSagaJpaEntity saga = start();
        orchestrator.onReply(reply(saga.getSagaId(), "T2", "COMPLETED", "t2-" + saga.getSagaId(), null));
        orchestrator.onReply(reply(saga.getSagaId(), "T3", "REJECTED", "t3-" + saga.getSagaId(), "TURNAROUND_CONFLICT"));

        assertEquals(SfoSagaState.COMPENSATING_T2, sagaStore.get(saga.getSagaId()).getState());
        assertEquals(SfoSagaOrchestrator.T2_COMPENSATE, sent.get(2)[0]);
        assertEquals(FlightOperationStatus.PENDING, opStore.get(saga.getFlightDesignator()).getStatus());

        // Airports & Routes answers with the T2 command id as correlationId
        orchestrator.onReply(reply(saga.getSagaId(), "T2", "COMPENSATED", "t2-" + saga.getSagaId(), null));
        assertEquals(SfoSagaState.REJECTED, sagaStore.get(saga.getSagaId()).getState());
        assertEquals("T3", sagaStore.get(saga.getSagaId()).getFailedStep());
        assertEquals(FlightOperationStatus.REJECTED, opStore.get(saga.getFlightDesignator()).getStatus());
    }

    @Test
    @DisplayName("Duplicate and late replies are ignored; same request returns the same saga")
    void idempotent() {
        SfoSagaJpaEntity saga = start();
        assertSame(saga, start());
        orchestrator.onReply(reply(saga.getSagaId(), "T2", "COMPLETED", "t2-" + saga.getSagaId(), null));
        orchestrator.onReply(reply(saga.getSagaId(), "T2", "COMPLETED", "t2-" + saga.getSagaId(), null));
        assertEquals(2, sent.size(), "the duplicate T2 reply does not send T3 twice");
        orchestrator.onReply(reply(saga.getSagaId(), "T3", "COMPENSATED", "x", null));
        assertEquals(SfoSagaState.AWAITING_T3, sagaStore.get(saga.getSagaId()).getState());
    }

    @Test
    @DisplayName("A command without answer is sent again, and after the limit the saga compensates")
    void resendAndTimeout() {
        SfoSagaJpaEntity saga = start();
        saga.setPendingSentAt(Instant.now().minusSeconds(60));
        assertEquals(1, orchestrator.resendPending());
        assertEquals(SfoSagaOrchestrator.T2_COMMAND, sent.get(1)[0]);
        assertEquals("t2-" + saga.getSagaId(), bodies.get(1).get("messageId"), "same messageId: the participant deduplicates");

        saga.setAttempts(3);
        saga.setPendingSentAt(Instant.now().minusSeconds(60));
        orchestrator.resendPending();
        assertEquals(SfoSagaState.COMPENSATING_T2, saga.getState());
        assertEquals("T2_TIMEOUT", saga.getReasonCode());
    }

    @Test
    @DisplayName("Unknown aircraft or bad times are refused before T1")
    void validation() {
        assertThrows(IllegalArgumentException.class, () -> orchestrator.start(new StartSfoRequest("TP1", "OPO", "LIS", "CS-XXX",
                OffsetDateTime.parse("2030-05-10T08:00:00Z"), OffsetDateTime.parse("2030-05-10T09:00:00Z")), "p"));
        assertThrows(IllegalArgumentException.class, () -> orchestrator.start(new StartSfoRequest("TP1", "OPO", "LIS", "CS-TKA",
                OffsetDateTime.parse("2030-05-10T09:00:00Z"), OffsetDateTime.parse("2030-05-10T08:00:00Z")), "p"));
        assertTrue(sent.isEmpty());
    }
}
