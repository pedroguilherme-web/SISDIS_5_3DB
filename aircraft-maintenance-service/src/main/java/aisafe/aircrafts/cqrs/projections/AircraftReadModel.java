package aisafe.aircrafts.cqrs.projections;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * Read model projection entity for fleet status.
 */
@Entity
@Table(name = "aircraft_read_model")
@Getter
@Setter
@NoArgsConstructor
public class AircraftReadModel {

    @Id
    @Column(name = "registration_number", length = 32)
    private String registrationNumber;

    @Column(name = "model_name")
    private String modelName;

    @Column(name = "status")
    private String status;

    @Column(name = "seat_capacity")
    private Integer seatCapacity;

    @Column(name = "max_range")
    private Double range;

    @Column(name = "total_operational_hours")
    private Double totalOperationalHours = 0.0;

    @Column(name = "pending_maintenance_count")
    private Integer pendingMaintenanceCount = 0;

    @Column(name = "readiness_status")
    private String readinessStatus = "READY_FOR_FLIGHT";

    @Column(name = "operational_summary")
    private String operationalSummary = "Fully operational; ready for scheduled flights";

    @Column(name = "last_updated")
    private Instant lastUpdated = Instant.now();

    /** Last version of the aircraft event stream applied by the event store projection (0 = none). */
    @Column(name = "stream_version")
    private Long streamVersion = 0L;

    /** Ids of the maintenance records still pending. The count is its size, so a repeated event changes nothing. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "aircraft_read_model_pending", joinColumns = @JoinColumn(name = "registration_number"))
    @Column(name = "record_id")
    private Set<String> pendingMaintenanceIds = new HashSet<>();

    /** Ids of the flights already counted, so the same flight.completed is never added twice. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "aircraft_read_model_flights", joinColumns = @JoinColumn(name = "registration_number"))
    @Column(name = "flight_id")
    private Set<String> completedFlightIds = new HashSet<>();

    public AircraftReadModel(String registrationNumber, String modelName, String status, Integer seatCapacity, Double range) {
        this.registrationNumber = registrationNumber;
        this.modelName = modelName;
        this.status = status;
        this.seatCapacity = seatCapacity;
        this.range = range;
        recalculateReadinessStatus();
    }

    public AircraftReadModel(String registrationNumber, String modelName, String status, Double totalOperationalHours, Integer pendingMaintenanceCount) {
        this.registrationNumber = registrationNumber;
        this.modelName = modelName;
        this.status = status;
        this.totalOperationalHours = totalOperationalHours != null ? totalOperationalHours : 0.0;
        this.pendingMaintenanceCount = pendingMaintenanceCount != null ? pendingMaintenanceCount : 0;
        recalculateReadinessStatus();
    }

    /** Marks a maintenance record as pending. Returns false when it was already pending. */
    public boolean addPendingMaintenance(String recordId) {
        boolean added = recordId != null && pendingMaintenanceIds.add(recordId);
        pendingMaintenanceCount = pendingMaintenanceIds.size();
        return added;
    }

    /** Removes a maintenance record from the pending ones (completed, canceled or deleted). */
    public boolean removePendingMaintenance(String recordId) {
        boolean removed = recordId != null && pendingMaintenanceIds.remove(recordId);
        pendingMaintenanceCount = pendingMaintenanceIds.size();
        return removed;
    }

    /** Adds the hours of a completed flight once. Returns false when that flight was already counted. */
    public boolean addFlightHours(String flightId, Double hours) {
        if (flightId != null && !completedFlightIds.add(flightId)) {
            return false;
        }
        double current = totalOperationalHours != null ? totalOperationalHours : 0.0;
        totalOperationalHours = current + (hours != null ? hours : 0.0);
        return true;
    }

    public void recalculateReadinessStatus() {
        this.lastUpdated = Instant.now();
        if ("UNDER_MAINTENANCE".equalsIgnoreCase(this.status)) {
            this.readinessStatus = "UNDER_MAINTENANCE";
            this.operationalSummary = "Currently undergoing scheduled maintenance servicing in hangar";
        } else if ("INACTIVE".equalsIgnoreCase(this.status)) {
            this.readinessStatus = "GROUNDED";
            this.operationalSummary = "Aircraft grounded or decommissioned; awaiting clearance";
        } else if (this.pendingMaintenanceCount != null && this.pendingMaintenanceCount > 0) {
            this.readinessStatus = "MAINTENANCE_DUE";
            this.operationalSummary = "Active in fleet; scheduled maintenance inspection is pending";
        } else {
            this.readinessStatus = "READY_FOR_FLIGHT";
            this.operationalSummary = "Optimal operational conditions; ready for scheduled flights";
        }
    }
}
