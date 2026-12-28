package aisafe.aircrafts.cqrs.projections;

import aisafe.aircrafts.eventsourcing.AircraftEventStore;
import aisafe.aircrafts.eventsourcing.AircraftEventTypes;
import aisafe.aircrafts.eventsourcing.AircraftEventUpcasters;
import aisafe.aircrafts.eventsourcing.AircraftState;
import aisafe.aircrafts.eventsourcing.MaintenanceEventPayload;
import aisafe.aircrafts.eventsourcing.StoredAircraftEvent;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Projection of the aircraft event store into the fleet read model (aircraft_read_model).
 *
 * <p>It reads the event store from its checkpoint and applies the events in order. Each read model row keeps
 * the last stream version applied, so an event that was already applied is skipped (idempotent) and an
 * older event never overwrites a newer one. The checkpoint goes back a few seconds on every run, so an
 * event whose transaction committed late is still seen.
 *
 * <p>{@link #rebuildFromScratch()} deletes the projection and replays all the events of all streams.
 * Flight hours come from the Flight Operations events, not from the aircraft stream, so they are kept.
 */
@Component
public class FleetEventStreamProjection {

    public static final String NAME = "fleet-read-model";
    private static final Logger log = LoggerFactory.getLogger(FleetEventStreamProjection.class);
    private static final Duration LATE_COMMIT_WINDOW = Duration.ofSeconds(5);

    private final AircraftEventStore eventStore;
    private final AircraftEventUpcasters upcasters;
    private final AircraftReadModelRepository readModels;
    private final ProjectionCheckpointRepository checkpoints;

    public FleetEventStreamProjection(AircraftEventStore eventStore, AircraftEventUpcasters upcasters,
                                      AircraftReadModelRepository readModels,
                                      ProjectionCheckpointRepository checkpoints) {
        this.eventStore = eventStore;
        this.upcasters = upcasters;
        this.readModels = readModels;
        this.checkpoints = checkpoints;
    }

    /** Applies the events stored since the checkpoint. Runs every second. */
    @Scheduled(fixedDelayString = "${aisafe.projections.poll-interval:PT1S}",
            initialDelayString = "${aisafe.projections.initial-delay:PT5S}")
    @Transactional
    public int catchUp() {
        ProjectionCheckpoint checkpoint = checkpoints.findById(NAME).orElseGet(() -> new ProjectionCheckpoint(NAME));
        Instant from = checkpoint.getLastOccurredAt() == null ? Instant.EPOCH
                : checkpoint.getLastOccurredAt().minus(LATE_COMMIT_WINDOW);
        int applied = 0;
        Instant last = checkpoint.getLastOccurredAt();
        List<StoredAircraftEvent> events;
        do {
            events = eventStore.loadAllEventsFrom(from);
            for (StoredAircraftEvent event : events) {
                if (apply(event)) {
                    applied++;
                }
                last = last == null || event.getOccurredAt().isAfter(last) ? event.getOccurredAt() : last;
            }
            Instant next = events.isEmpty() ? from : events.get(events.size() - 1).getOccurredAt();
            if (!next.isAfter(from)) {
                break;
            }
            from = next;
        } while (events.size() == 500);
        if (last != null) {
            checkpoint.setLastOccurredAt(last);
            checkpoints.save(checkpoint);
        }
        if (applied > 0) {
            log.info("Fleet projection applied {} events from the event store", applied);
        }
        return applied;
    }

    /** Deletes the read model and replays every event of the event store. */
    @Transactional
    public RebuildResult rebuildFromScratch() {
        Map<String, Double> hours = new HashMap<>();
        Map<String, Set<String>> flights = new HashMap<>();
        for (AircraftReadModel m : readModels.findAll()) {
            hours.put(m.getRegistrationNumber(), m.getTotalOperationalHours());
            flights.put(m.getRegistrationNumber(), new java.util.HashSet<>(m.getCompletedFlightIds()));
        }
        readModels.deleteAll();
        readModels.flush();

        int events = 0;
        for (StoredAircraftEvent event : eventStore.loadAllEvents()) {
            apply(event);
            events++;
        }
        for (AircraftReadModel model : readModels.findAll()) {
            if (hours.containsKey(model.getRegistrationNumber())) {
                model.setTotalOperationalHours(hours.get(model.getRegistrationNumber()));
                model.setCompletedFlightIds(flights.get(model.getRegistrationNumber()));
                readModels.save(model);
            }
        }
        ProjectionCheckpoint checkpoint = checkpoints.findById(NAME).orElseGet(() -> new ProjectionCheckpoint(NAME));
        checkpoint.setLastOccurredAt(Instant.now());
        checkpoints.save(checkpoint);
        long aircraft = readModels.count();
        log.info("Fleet projection rebuilt from scratch: {} events replayed, {} aircraft", events, aircraft);
        return new RebuildResult(events, aircraft);
    }

    /** Applies one event. Returns false when it was already applied. */
    boolean apply(StoredAircraftEvent event) {
        String reg = event.getStreamId();
        AircraftReadModel model = readModels.findByRegistrationNumber(reg).orElse(null);
        long applied = model != null && model.getStreamVersion() != null ? model.getStreamVersion() : 0L;
        if (event.getVersion() <= applied) {
            return false;
        }
        JsonNode payload = upcasters.upcast(event.getEventType(), event.getSchemaVersion(),
                eventStore.readTree(event.getPayload()));

        if (AircraftEventTypes.carriesState(event.getEventType())) {
            AircraftState state = eventStore.treeToValue(payload, AircraftState.class);
            if (AircraftState.REMOVED.equals(state.status())) {
                if (model == null) {
                    return false;
                }
                readModels.delete(model);
                return true;
            }
            if (model == null && wasRemovedLater(reg, event.getVersion())) {
                // Replay of an aircraft that was removed afterwards: no row to create.
                return false;
            }
            if (model == null) {
                model = new AircraftReadModel(reg, state.modelName(), state.status(), state.seatCapacity(), state.range());
            }
            model.setModelName(state.modelName());
            model.setStatus(state.status());
            model.setSeatCapacity(state.seatCapacity());
            model.setRange(state.range());
        } else if (AircraftEventTypes.isMaintenance(event.getEventType()) && model != null) {
            MaintenanceEventPayload m = eventStore.treeToValue(payload, MaintenanceEventPayload.class);
            if (AircraftEventTypes.MAINTENANCE_RECORDED.equals(event.getEventType())
                    && Set.of("PLANNED", "IN_PROGRESS").contains(m.status())) {
                model.addPendingMaintenance(m.recordId());
            } else {
                model.removePendingMaintenance(m.recordId());
            }
        } else if (model == null) {
            // Reservation events of a stream not projected yet: nothing to show in the fleet view.
            return false;
        }
        model.setStreamVersion(event.getVersion());
        model.recalculateReadinessStatus();
        readModels.save(model);
        return true;
    }

    private boolean wasRemovedLater(String streamId, long version) {
        return eventStore.loadStreamAfterVersion(streamId, version).stream()
                .anyMatch(e -> AircraftEventTypes.AIRCRAFT_REMOVED.equals(e.getEventType()));
    }

    public record RebuildResult(int eventsReplayed, long aircraft) {
    }
}
