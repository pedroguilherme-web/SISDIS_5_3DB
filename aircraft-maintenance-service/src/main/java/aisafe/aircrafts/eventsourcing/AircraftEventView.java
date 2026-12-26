package aisafe.aircrafts.eventsourcing;

import java.time.Instant;
import java.util.Map;

/**
 * One event of the aircraft stream, as shown in the audit trail. The payload is a plain map so that any
 * JSON library of the web layer writes it as the original JSON object.
 */
public record AircraftEventView(
        long version,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String principal,
        String correlationId,
        Map<String, Object> payload) {
}
