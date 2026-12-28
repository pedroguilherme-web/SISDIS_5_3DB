package aisafe.aircrafts.eventsourcing;

/**
 * Payload of the maintenance events of the aircraft stream (MaintenanceRecorded, MaintenanceCompleted,
 * MaintenanceCanceled). The maintenance record itself stays in the maintenance tables; the stream keeps
 * what happened to the aircraft and when.
 */
public record MaintenanceEventPayload(
        String recordId,
        String status,
        String startDate,
        Integer expectedDuration,
        String description) {
}
