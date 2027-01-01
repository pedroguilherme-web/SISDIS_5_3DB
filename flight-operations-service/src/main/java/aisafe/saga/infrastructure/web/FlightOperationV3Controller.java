package aisafe.saga.infrastructure.web;

import aisafe.saga.application.AircraftCatalog;
import aisafe.saga.application.SfoSagaOrchestrator;
import aisafe.saga.application.StartSfoRequest;
import aisafe.saga.infrastructure.persistence.FlightOperationJpaEntity;
import aisafe.saga.infrastructure.persistence.FlightOperationRepository;
import aisafe.saga.infrastructure.persistence.SfoSagaJpaEntity;
import aisafe.saga.infrastructure.persistence.SfoSagaRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * API v3 of flight operations (variant A1: identified by the flight designator, e.g. TP1234-20261229).
 * POST starts the SFO Saga and answers 202 Accepted; GET shows the operation and the state of its saga.
 */
@RestController
@RequestMapping("/api/v3/flight-operations")
public class FlightOperationV3Controller {

    private final SfoSagaOrchestrator orchestrator;
    private final FlightOperationRepository operations;
    private final SfoSagaRepository sagas;

    public FlightOperationV3Controller(SfoSagaOrchestrator orchestrator, FlightOperationRepository operations,
                                       SfoSagaRepository sagas) {
        this.orchestrator = orchestrator;
        this.operations = operations;
        this.sagas = sagas;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> schedule(@Valid @RequestBody StartSfoRequest request, Authentication auth) {
        SfoSagaJpaEntity saga = orchestrator.start(request, auth == null ? "anonymous" : auth.getName());
        return ResponseEntity.accepted()
                .location(URI.create("/api/v3/flight-operations/" + saga.getFlightDesignator()))
                .body(view(operations.findById(saga.getFlightDesignator()).orElseThrow(), saga));
    }

    @GetMapping("/{flightDesignator}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String flightDesignator) {
        return operations.findById(flightDesignator.toUpperCase())
                .map(op -> ResponseEntity.ok(view(op, sagas.findById(op.getSagaId()).orElse(null))))
                .orElse(ResponseEntity.notFound().build());
    }

    private static Map<String, Object> view(FlightOperationJpaEntity op, SfoSagaJpaEntity saga) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("flightDesignator", op.getFlightDesignator());
        v.put("status", op.getStatus().name());
        v.put("originIataCode", op.getOriginIataCode());
        v.put("destinationIataCode", op.getDestinationIataCode());
        v.put("aircraftRegistration", op.getAircraftRegistration());
        v.put("departureDateTime", op.getDepartureDateTime().toString());
        v.put("arrivalDateTime", op.getArrivalDateTime().toString());
        if (saga != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("sagaId", saga.getSagaId());
            s.put("state", saga.getState().name());
            s.put("failedStep", saga.getFailedStep());
            s.put("reasonCode", saga.getReasonCode());
            s.put("reason", saga.getReason());
            s.put("aircraftModelName", saga.getAircraftModelName());
            s.put("minimumRunwayLengthMeters", saga.getMinimumRunwayLengthMeters());
            s.put("aircraftReservationId", saga.getReservationId());
            s.put("traceId", saga.getTraceId());
            v.put("saga", s);
        }
        return v;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    /** Graceful degradation: without the aircraft data no saga is started. */
    @ExceptionHandler(AircraftCatalog.CatalogUnavailableException.class)
    public ResponseEntity<Map<String, String>> unavailable(AircraftCatalog.CatalogUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30")
                .body(Map.of("error", e.getMessage()));
    }
}
