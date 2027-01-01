package aisafe.saga.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;

/** Request to schedule a flight operation (starts the SFO Saga). */
public record StartSfoRequest(
        @NotBlank String flightNumber,
        @NotBlank String originIataCode,
        @NotBlank String destinationIataCode,
        @NotBlank String aircraftRegistration,
        @NotNull OffsetDateTime departureDateTime,
        @NotNull OffsetDateTime arrivalDateTime) {
}
