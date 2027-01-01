package aisafe.aircrafts.eventsourcing;

import java.time.Instant;
import java.util.List;

/**
 * State of an aircraft at a given instant, rebuilt from its event stream.
 *
 * @param version       version of the last event applied (0 if the stream was empty at that instant)
 * @param lastEventType type of the last event applied
 * @param lastPrincipal who caused the last event (taken from the JWT)
 * @param lastChangedAt when the last event happened
 * @param activeReservations reservations (T3) that were active at that instant
 */
public record AircraftStateAt(
        String registrationNumber,
        Instant at,
        long version,
        AircraftState state,
        String lastEventType,
        String lastPrincipal,
        Instant lastChangedAt,
        List<ReservationEventPayload> activeReservations) {
}
