package aisafe.aircrafts.eventsourcing;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * One event of the aircraft stream, as shown in the audit trail.
 */
public record AircraftEventView(
        long version,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String principal,
        String correlationId,
        JsonNode payload) {
}
