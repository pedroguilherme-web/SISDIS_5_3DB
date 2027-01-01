package aisafe.aircrafts.cqrs.events;

import aisafe.shared.domain.events.DomainEvent;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Published every time an aircraft is edited. Carries the full snapshot of the fields
 * that the read model shows, so a replica can overwrite its row without asking anyone.
 */
public class AircraftUpdatedEvent extends DomainEvent {

    private final String registrationNumber;
    private final String modelName;
    private final String status;
    private final Integer seatCapacity;
    private final Double range;

    @JsonCreator
    public AircraftUpdatedEvent(
            @JsonProperty("registrationNumber") String registrationNumber,
            @JsonProperty("modelName") String modelName,
            @JsonProperty("status") String status,
            @JsonProperty("seatCapacity") Integer seatCapacity,
            @JsonProperty("range") Double range) {
        super("AIRCRAFT_UPDATED");
        this.registrationNumber = registrationNumber;
        this.modelName = modelName;
        this.status = status;
        this.seatCapacity = seatCapacity;
        this.range = range;
    }

    public String getRegistrationNumber() {
        return registrationNumber;
    }

    public String getModelName() {
        return modelName;
    }

    public String getStatus() {
        return status;
    }

    public Integer getSeatCapacity() {
        return seatCapacity;
    }

    public Double getRange() {
        return range;
    }
}
