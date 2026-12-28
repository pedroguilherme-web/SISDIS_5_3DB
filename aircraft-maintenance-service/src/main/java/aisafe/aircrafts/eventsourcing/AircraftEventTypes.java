package aisafe.aircrafts.eventsourcing;

/**
 * Canonical event types recorded in the aircraft event stream.
 */
public final class AircraftEventTypes {

    public static final String AIRCRAFT_REGISTERED = "AircraftRegistered";
    public static final String AIRCRAFT_UPDATED = "AircraftUpdated";
    public static final String AIRCRAFT_STATUS_CHANGED = "AircraftStatusChanged";
    public static final String AIRCRAFT_RESERVED = "AircraftReserved";
    public static final String RESERVATION_RELEASED = "ReservationReleased";
    public static final String MAINTENANCE_RECORDED = "MaintenanceRecorded";
    public static final String AIRCRAFT_GROUNDED = "AircraftGrounded";
    public static final String AIRCRAFT_RETURNED_TO_SERVICE = "AircraftReturnedToService";
    public static final String AIRCRAFT_REMOVED = "AircraftRemoved";
    public static final String MAINTENANCE_COMPLETED = "MaintenanceCompleted";
    public static final String MAINTENANCE_CANCELED = "MaintenanceCanceled";

    /** Events whose payload is the full aircraft state. */
    public static boolean carriesState(String eventType) {
        return AIRCRAFT_REGISTERED.equals(eventType) || AIRCRAFT_UPDATED.equals(eventType)
                || AIRCRAFT_STATUS_CHANGED.equals(eventType) || AIRCRAFT_GROUNDED.equals(eventType)
                || AIRCRAFT_RETURNED_TO_SERVICE.equals(eventType) || AIRCRAFT_REMOVED.equals(eventType);
    }

    public static boolean isMaintenance(String eventType) {
        return MAINTENANCE_RECORDED.equals(eventType) || MAINTENANCE_COMPLETED.equals(eventType)
                || MAINTENANCE_CANCELED.equals(eventType);
    }

    private AircraftEventTypes() {
    }
}
