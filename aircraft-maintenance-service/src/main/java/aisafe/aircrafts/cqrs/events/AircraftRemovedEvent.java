package aisafe.aircrafts.cqrs.events;

import aisafe.shared.domain.events.DomainEvent;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Published when an aircraft is deleted, so every replica removes it from the read model.
 */
public class AircraftRemovedEvent extends DomainEvent {

    private final String registrationNumber;

    @JsonCreator
    public AircraftRemovedEvent(@JsonProperty("registrationNumber") String registrationNumber) {
        super("AIRCRAFT_REMOVED");
        this.registrationNumber = registrationNumber;
    }

    public String getRegistrationNumber() {
        return registrationNumber;
    }
}
