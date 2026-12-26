package aisafe.saga.infrastructure.messaging;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.OffsetDateTime;

/**
 * Message contract of step T3 of the SFO Saga (Schedule Flight Operation).
 * Same style as the T2 contract of Airports &amp; Routes: commands and replies go through the
 * {@code aisafe.saga} exchange and are correlated by {@code sagaId} and {@code messageId}.
 */
public final class SagaT3Messages {

    private SagaT3Messages() {
    }

    /**
     * Orchestrator asks to reserve the aircraft for the flight window.
     * {@code requestedBy} is the user (from the JWT) who started the saga; it is recorded in the event store.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record T3Command(
            String messageId,
            String sagaId,
            String flightDesignator,
            String operationId,
            String aircraftRegistration,
            OffsetDateTime departureDateTime,
            OffsetDateTime arrivalDateTime,
            String requestedBy
    ) {
    }

    /** Orchestrator asks to undo T3 (release the reservation of this saga). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record T3Compensation(
            String messageId,
            String correlationId,
            String sagaId,
            String flightDesignator,
            String aircraftRegistration
    ) {
    }

    /** Reply to the orchestrator. Status: COMPLETED, REJECTED or COMPENSATED. */
    public record T3Response(
            String messageId,
            String correlationId,
            String sagaId,
            String flightDesignator,
            String traceId,
            String step,
            String status,
            String reasonCode,
            String reason,
            String aircraftRegistration,
            String reservationId,
            OffsetDateTime departureDateTime,
            OffsetDateTime arrivalDateTime
    ) {
    }
}
