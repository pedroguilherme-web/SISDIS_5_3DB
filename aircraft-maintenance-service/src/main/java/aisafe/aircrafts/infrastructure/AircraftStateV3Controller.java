package aisafe.aircrafts.infrastructure;

import aisafe.aircrafts.domain.AircraftNotFoundException;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.aircrafts.eventsourcing.AircraftEventView;
import aisafe.aircrafts.eventsourcing.AircraftHistory;
import aisafe.aircrafts.eventsourcing.AircraftStateAt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * API v3 of the aircraft event stream: temporal queries and audit trail (Assignment 3, WP1 c).
 */
@RestController
@RequestMapping("/api/v3/aircraft")
@Tag(name = "Aircraft event sourcing (v3)", description = "State of an aircraft at any past instant and its event history")
public class AircraftStateV3Controller {

    private final AircraftHistory history;

    public AircraftStateV3Controller(AircraftHistory history) {
        this.history = history;
    }

    @Operation(summary = "State of an aircraft at a past instant",
            description = "Rebuilt from the last snapshot at or before the instant plus the events after it. "
                    + "Without 'at', returns the current state.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "State at the given instant"),
            @ApiResponse(responseCode = "400", description = "Invalid registration or instant"),
            @ApiResponse(responseCode = "404", description = "The aircraft had no events at that instant")
    })
    @GetMapping("/{id}/state")
    public ResponseEntity<AircraftStateAt> stateAt(
            @Parameter(description = "Aircraft registration, e.g. CS-TKA") @PathVariable String id,
            @Parameter(description = "ISO-8601 instant, e.g. 2026-12-29T10:15:00Z")
            @RequestParam(required = false) String at) {
        String registration = new RegistrationNumber(id).getNumber();
        Instant instant = parseInstant(at);
        AircraftStateAt state = history.stateAt(registration, instant)
                .orElseThrow(() -> new AircraftNotFoundException(
                        "Aircraft " + registration + " has no events at or before " + instant + "."));
        return ResponseEntity.ok(state);
    }

    @Operation(summary = "Event history of an aircraft",
            description = "Every event of the stream, oldest first, with who caused it. Acts as the audit trail.")
    @GetMapping("/{id}/events")
    public ResponseEntity<List<AircraftEventView>> events(@PathVariable String id) {
        String registration = new RegistrationNumber(id).getNumber();
        List<AircraftEventView> events = history.events(registration);
        if (events.isEmpty()) {
            throw new AircraftNotFoundException("Aircraft " + registration + " has no events.");
        }
        return ResponseEntity.ok(events);
    }

    private static Instant parseInstant(String at) {
        if (at == null || at.isBlank()) {
            return Instant.now();
        }
        try {
            return OffsetDateTime.parse(at).toInstant();
        } catch (DateTimeParseException ex) {
            try {
                return Instant.parse(at);
            } catch (DateTimeParseException ignored) {
                throw new IllegalArgumentException("Parameter 'at' must be an ISO-8601 instant, e.g. 2026-12-29T10:15:00Z.");
            }
        }
    }
}
