package aisafe.saga.infrastructure.messaging;

import java.time.OffsetDateTime;

public final class SagaT2Messages {

    private SagaT2Messages() {}

    public record T2Command(
            String messageId,
            String sagaId,
            String flightDesignator,
            String operationId,
            String originIataCode,
            String destinationIataCode,
            String aircraftModelName,
            Integer minimumRunwayLengthMeters,
            OffsetDateTime departureDateTime
    ) {}

    public record T2Compensation(
            String messageId,
            String correlationId,
            String sagaId,
            String flightDesignator,
            String originIataCode,
            OffsetDateTime departureDateTime
    ) {}

    public record T2Response(
            String messageId,
            String correlationId,
            String sagaId,
            String flightDesignator,
            String traceId,
            String step,
            String status,
            String reasonCode,
            String reason,
            OffsetDateTime departureDateTime,
            String originIataCode,
            String destinationIataCode
    ) {}
}
