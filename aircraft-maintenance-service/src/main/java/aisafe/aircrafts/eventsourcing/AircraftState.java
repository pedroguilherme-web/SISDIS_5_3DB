package aisafe.aircrafts.eventsourcing;

import aisafe.aircrafts.domain.Aircraft;

import java.util.List;

/**
 * State of an aircraft as derived from its event stream. It is both the payload of the
 * registration and update events and the content of a snapshot.
 */
public record AircraftState(
        String registrationNumber,
        String modelName,
        String status,
        String manufacturingDate,
        Integer seatCapacity,
        Double range,
        List<String> features) {

    /** Status of the state after AircraftRemoved. */
    public static final String REMOVED = "REMOVED";

    public static AircraftState from(Aircraft aircraft) {
        return new AircraftState(
                aircraft.getRegistrationNumber().getNumber(),
                aircraft.getModel().getModelName(),
                aircraft.getStatus().name(),
                aircraft.getManufacturingDate().toString(),
                aircraft.getSeatCapacity(),
                aircraft.getRange(),
                List.copyOf(aircraft.getFeatures()));
    }
}
