package aisafe.saga.application;

import java.util.Optional;

/** Data of an aircraft needed by the SFO Saga (model and minimum runway length for rule R2). */
public interface AircraftCatalog {

    Optional<AircraftInfo> find(String registration);

    record AircraftInfo(String registration, String status, String modelName, int minimumRunwayLengthMeters) {
    }

    /** The catalogue could not be reached: the saga is not started (fail fast, nothing to compensate). */
    class CatalogUnavailableException extends RuntimeException {
        public CatalogUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
