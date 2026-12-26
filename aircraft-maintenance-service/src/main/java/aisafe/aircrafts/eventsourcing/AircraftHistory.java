package aisafe.aircrafts.eventsourcing;

import aisafe.aircrafts.domain.Aircraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Records changes to an aircraft in its event stream and rebuilds its state from it.
 */
@Service
@Transactional
public class AircraftHistory {

    private static final int SCHEMA_VERSION = 1;
    private static final Logger log = LoggerFactory.getLogger(AircraftHistory.class);

    private final AircraftEventStore eventStore;

    public AircraftHistory(AircraftEventStore eventStore) {
        this.eventStore = eventStore;
    }

    public void recordRegistration(Aircraft aircraft) {
        append(AircraftEventTypes.AIRCRAFT_REGISTERED, AircraftState.from(aircraft));
    }

    public void recordUpdate(Aircraft aircraft) {
        append(AircraftEventTypes.AIRCRAFT_UPDATED, AircraftState.from(aircraft));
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

    private AircraftState apply(AircraftState state, StoredAircraftEvent event) {
        return switch (event.getEventType()) {
            case AircraftEventTypes.AIRCRAFT_REGISTERED, AircraftEventTypes.AIRCRAFT_UPDATED ->
                    eventStore.deserialize(event.getPayload(), AircraftState.class);
            default -> state;
        };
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
