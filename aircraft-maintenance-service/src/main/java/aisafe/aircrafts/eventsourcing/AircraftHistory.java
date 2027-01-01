package aisafe.aircrafts.eventsourcing;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.RegistrationNumber;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Records changes to an aircraft in its event stream and rebuilds its state from it.
 */
@Service
@Transactional
public class AircraftHistory {

    private static final int SCHEMA_VERSION = AircraftEventUpcasters.CURRENT_SCHEMA_VERSION;
    private static final Logger log = LoggerFactory.getLogger(AircraftHistory.class);

    private final AircraftEventStore eventStore;
    private final AircraftEventUpcasters upcasters;
    private AircraftRepository aircraftRepository;

    @Autowired
    public AircraftHistory(AircraftEventStore eventStore, AircraftEventUpcasters upcasters) {
        this.eventStore = eventStore;
        this.upcasters = upcasters;
    }

    public AircraftHistory(AircraftEventStore eventStore) {
        this(eventStore, AircraftEventUpcasters.none());
    }

    public void recordRegistration(Aircraft aircraft) {
        append(AircraftEventTypes.AIRCRAFT_REGISTERED, AircraftState.from(aircraft));
    }

    @Autowired(required = false)
    public void setAircraftRepository(AircraftRepository aircraftRepository) {
        this.aircraftRepository = aircraftRepository;
    }

    public void recordUpdate(Aircraft aircraft) {
        append(AircraftEventTypes.AIRCRAFT_UPDATED, AircraftState.from(aircraft));
    }

    /**
     * Change of the aircraft details. A change to INACTIVE is recorded as AircraftGrounded and a change
     * from INACTIVE back to service as AircraftReturnedToService (INACTIVE is the grounded state of the
     * domain); other changes are AircraftUpdated. The payload is always the full new state.
     */
    public void recordChange(Aircraft aircraft, AircraftStatus previousStatus) {
        AircraftStatus now = aircraft.getStatus();
        String type = AircraftEventTypes.AIRCRAFT_UPDATED;
        if (now == AircraftStatus.INACTIVE && previousStatus != AircraftStatus.INACTIVE) {
            type = AircraftEventTypes.AIRCRAFT_GROUNDED;
        } else if (previousStatus == AircraftStatus.INACTIVE && now != AircraftStatus.INACTIVE) {
            type = AircraftEventTypes.AIRCRAFT_RETURNED_TO_SERVICE;
        }
        append(type, AircraftState.from(aircraft));
    }

    /** The aircraft was removed from the fleet. The stream is kept: it is the audit trail. */
    public void recordRemoval(Aircraft aircraft) {
        startStreamIfMissing(aircraft);
        AircraftState last = AircraftState.from(aircraft);
        append(AircraftEventTypes.AIRCRAFT_REMOVED, new AircraftState(last.registrationNumber(), last.modelName(),
                AircraftState.REMOVED, last.manufacturingDate(), last.seatCapacity(), last.range(), last.features()));
    }

    /**
     * Maintenance event of the aircraft (MaintenanceRecorded, MaintenanceCompleted or MaintenanceCanceled).
     * Aircraft created before event sourcing get their registration event first.
     */
    public void recordMaintenanceChange(String registrationNumber, String eventType, MaintenanceEventPayload payload) {
        if (eventStore.getCurrentVersion(registrationNumber) == 0 && aircraftRepository != null) {
            aircraftRepository.findByRegistrationNumber(new RegistrationNumber(registrationNumber))
                    .ifPresent(this::recordRegistration);
        }
        appendNonStateEvent(registrationNumber, eventType, payload, null, eventStore.getCurrentVersion(registrationNumber));
    }

    /**
     * Aircraft created before event sourcing (e.g. seed data) have no stream yet. Their state
     * before the first change is recorded as the registration event.
     */
    public void startStreamIfMissing(Aircraft aircraft) {
        if (eventStore.getCurrentVersion(aircraft.getRegistrationNumber().getNumber()) == 0) {
            recordRegistration(aircraft);
        }
    }

    /** Latest snapshot plus the events that came after it. */
    @Transactional(readOnly = true)
    public Optional<AircraftState> rebuild(String registrationNumber) {
        Optional<AircraftSnapshotEntity> snapshot = eventStore.loadLatestSnapshot(registrationNumber);
        AircraftState state = snapshot
                .map(s -> eventStore.deserialize(s.getStatePayload(), AircraftState.class))
                .orElse(null);
        long snapshotVersion = snapshot.map(AircraftSnapshotEntity::getVersion).orElse(0L);

        for (StoredAircraftEvent event : eventStore.loadStreamAfterVersion(registrationNumber, snapshotVersion)) {
            state = apply(state, event);
        }
        return Optional.ofNullable(state);
    }

    /**
     * State of the aircraft at a past instant: the last snapshot taken at or before that instant,
     * plus only the events after the snapshot that happened until that instant.
     */
    @Transactional(readOnly = true)
    public Optional<AircraftStateAt> stateAt(String registrationNumber, Instant at) {
        Optional<AircraftSnapshotEntity> snapshot = eventStore.loadLatestSnapshotAtOrBefore(registrationNumber, at);
        AircraftState state = snapshot
                .map(s -> eventStore.deserialize(s.getStatePayload(), AircraftState.class))
                .orElse(null);
        long version = snapshot.map(AircraftSnapshotEntity::getVersion).orElse(0L);

        StoredAircraftEvent last = null;
        for (StoredAircraftEvent event : eventStore.loadStreamAfterVersionUntil(registrationNumber, version, at)) {
            state = apply(state, event);
            version = event.getVersion();
            last = event;
        }
        if (state == null) {
            return Optional.empty();
        }
        if (last == null) {
            // Only the snapshot applies: the last event is the one the snapshot was taken at.
            last = eventStore.loadStream(registrationNumber).stream()
                    .filter(e -> e.getVersion() == snapshot.get().getVersion())
                    .findFirst()
                    .orElse(null);
        }
        return Optional.of(new AircraftStateAt(
                registrationNumber, at, version, state,
                last != null ? last.getEventType() : null,
                last != null ? last.getPrincipal() : null,
                last != null ? last.getOccurredAt() : null,
                activeReservationsAt(registrationNumber, at)));
    }

    /** Reservations made and not released until the instant, replayed from the stream. */
    private List<ReservationEventPayload> activeReservationsAt(String registrationNumber, Instant at) {
        java.util.Map<String, ReservationEventPayload> active = new java.util.LinkedHashMap<>();
        for (StoredAircraftEvent event : eventStore.loadStreamUntil(registrationNumber, at)) {
            if (AircraftEventTypes.AIRCRAFT_RESERVED.equals(event.getEventType())) {
                ReservationEventPayload r = eventStore.treeToValue(currentPayload(event), ReservationEventPayload.class);
                active.put(r.reservationId(), r);
            } else if (AircraftEventTypes.RESERVATION_RELEASED.equals(event.getEventType())) {
                ReservationEventPayload r = eventStore.treeToValue(currentPayload(event), ReservationEventPayload.class);
                active.remove(r.reservationId());
            }
        }
        return List.copyOf(active.values());
    }

    /** Current version of the aircraft stream (0 when it has no events). */
    @Transactional(readOnly = true)
    public long currentVersion(String registrationNumber) {
        return eventStore.getCurrentVersion(registrationNumber);
    }

    /**
     * AircraftReserved event (T3), appended with the stream version read <b>before</b> the reservation was
     * checked. If another replica appended to the stream since then, this fails with ConcurrencyException.
     */
    public StoredAircraftEvent recordReservation(String registrationNumber, ReservationEventPayload reservation,
                                                 String principal, long expectedVersion) {
        return appendNonStateEvent(registrationNumber, AircraftEventTypes.AIRCRAFT_RESERVED, reservation, principal, expectedVersion);
    }

    /** ReservationReleased event (compensation of T3). */
    public StoredAircraftEvent recordReservationReleased(String registrationNumber, ReservationEventPayload reservation, String principal) {
        return appendNonStateEvent(registrationNumber, AircraftEventTypes.RESERVATION_RELEASED, reservation, principal,
                eventStore.getCurrentVersion(registrationNumber));
    }

    /** MaintenanceRecorded event, so the stream also shows when maintenance was planned. */
    public StoredAircraftEvent recordMaintenance(String registrationNumber, Object maintenance) {
        return appendNonStateEvent(registrationNumber, AircraftEventTypes.MAINTENANCE_RECORDED, maintenance, null,
                eventStore.getCurrentVersion(registrationNumber));
    }

    /**
     * Appends an event that does not change the aircraft details (reservation, maintenance).
     * The snapshot, when due, keeps the current aircraft state. Without an explicit principal, the one of
     * the security context is used ("system" when there is none).
     */
    private StoredAircraftEvent appendNonStateEvent(String streamId, String eventType, Object payload, String principal,
                                                    long expected) {
        String who = principal != null && !principal.isBlank() ? principal : currentPrincipal();
        StoredAircraftEvent event = eventStore.appendEvent(
                streamId, expected, eventType, SCHEMA_VERSION, payload, UUID.randomUUID().toString(), who);
        log.info("Event stored: {} v{} {} by {}", streamId, event.getVersion(), eventType, event.getPrincipal());
        if (eventStore.shouldTakeSnapshot(event.getVersion())) {
            rebuild(streamId).ifPresent(state -> {
                eventStore.saveSnapshot(streamId, event.getVersion(), state, event.getOccurredAt());
                log.info("Snapshot stored: {} at version {}", streamId, event.getVersion());
            });
        }
        return event;
    }

    /** All events of the aircraft stream, oldest first. Used as the audit trail. */
    @Transactional(readOnly = true)
    public List<AircraftEventView> events(String registrationNumber) {
        return eventStore.loadStream(registrationNumber).stream()
                .map(e -> new AircraftEventView(
                        e.getVersion(), e.getEventType(), e.getSchemaVersion(), e.getOccurredAt(),
                        e.getPrincipal(), e.getCorrelationId(), eventStore.toMap(currentPayload(e))))
                .toList();
    }

    private AircraftState apply(AircraftState state, StoredAircraftEvent event) {
        return switch (event.getEventType()) {
            case AircraftEventTypes.AIRCRAFT_REGISTERED, AircraftEventTypes.AIRCRAFT_UPDATED,
                 AircraftEventTypes.AIRCRAFT_STATUS_CHANGED, AircraftEventTypes.AIRCRAFT_GROUNDED,
                 AircraftEventTypes.AIRCRAFT_RETURNED_TO_SERVICE, AircraftEventTypes.AIRCRAFT_REMOVED ->
                    eventStore.treeToValue(currentPayload(event), AircraftState.class);
            default -> state;
        };
    }

    /** Payload of the event in the current schema version (old versions go through the upcasters). */
    private com.fasterxml.jackson.databind.JsonNode currentPayload(StoredAircraftEvent event) {
        return upcasters.upcast(event.getEventType(), event.getSchemaVersion(), eventStore.readTree(event.getPayload()));
    }

    private void append(String eventType, AircraftState newState) {
        String streamId = newState.registrationNumber();
        StoredAircraftEvent event = eventStore.appendEvent(
                streamId, eventStore.getCurrentVersion(streamId), eventType, SCHEMA_VERSION,
                newState, UUID.randomUUID().toString(), currentPrincipal());
        log.info("Event stored: {} v{} {} status={} by {}", streamId, event.getVersion(), eventType,
                newState.status(), event.getPrincipal());

        if (eventStore.shouldTakeSnapshot(event.getVersion())) {
            eventStore.saveSnapshot(streamId, event.getVersion(), newState, event.getOccurredAt());
            log.info("Snapshot stored: {} at version {}", streamId, event.getVersion());
        }
    }

    private String currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null ? authentication.getName() : "system";
    }
}
