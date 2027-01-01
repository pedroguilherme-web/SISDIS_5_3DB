package aisafe.saga.domain;

/** Status of a flight operation created by the SFO Saga (T1 creates it PENDING, T4 confirms it). */
public enum FlightOperationStatus {
    PENDING,
    SCHEDULED,
    REJECTED
}
