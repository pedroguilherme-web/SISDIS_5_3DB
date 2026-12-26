package aisafe.aircrafts.eventsourcing;

import java.time.Instant;

/**
 * Payload of the AircraftReserved and ReservationReleased events (SFO Saga, step T3).
 */
public record ReservationEventPayload(
        String reservationId,
        String sagaId,
        String flightDesignator,
        Instant departureAt,
        Instant arrivalAt,
        String reason) {
}
