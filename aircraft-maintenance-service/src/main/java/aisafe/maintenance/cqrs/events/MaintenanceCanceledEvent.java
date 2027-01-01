package aisafe.maintenance.cqrs.events;

import aisafe.shared.domain.events.DomainEvent;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Published when a maintenance record stops being pending without being completed:
 * it was canceled or deleted.
 */
public class MaintenanceCanceledEvent extends DomainEvent {

    private final String recordId;
    private final String registrationNumber;
    private final String reason;

    @JsonCreator
    public MaintenanceCanceledEvent(
            @JsonProperty("recordId") String recordId,
            @JsonProperty("registrationNumber") String registrationNumber,
            @JsonProperty("reason") String reason) {
        super("MAINTENANCE_CANCELED");
        this.recordId = recordId;
        this.registrationNumber = registrationNumber;
        this.reason = reason;
    }

    public String getRecordId() {
        return recordId;
    }

    public String getRegistrationNumber() {
        return registrationNumber;
    }

    public String getReason() {
        return reason;
    }
}
