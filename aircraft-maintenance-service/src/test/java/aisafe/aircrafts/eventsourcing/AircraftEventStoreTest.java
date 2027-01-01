package aisafe.aircrafts.eventsourcing;

import aisafe.shared.domain.ConcurrencyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("jpa")
@Import(AircraftEventStore.class)
@DisplayName("AircraftEventStore Tests")
class AircraftEventStoreTest {

    @Autowired
    private AircraftEventStore eventStore;

    @Test
    @DisplayName("Appends events sequentially with audit metadata and increments stream version")
    void appendsEventsSequentially() {
        String streamId = "CS-ES1";

        StoredAircraftEvent e1 = eventStore.appendEvent(
                streamId, 0L, AircraftEventTypes.AIRCRAFT_REGISTERED, 1,
                Map.of("modelName", "Airbus A320neo", "status", "AVAILABLE"),
                "saga-001", "atcc-user");

        StoredAircraftEvent e2 = eventStore.appendEvent(
                streamId, 1L, AircraftEventTypes.AIRCRAFT_RESERVED, 1,
                Map.of("flightDesignator", "TP101-20261229"),
                "saga-002", "flight-planner");

        assertEquals(1L, e1.getVersion());
        assertEquals(2L, e2.getVersion());
        assertEquals("atcc-user", e1.getPrincipal());
        assertEquals("saga-001", e1.getCorrelationId());
        assertEquals(1, e1.getSchemaVersion());
        assertEquals(2L, eventStore.getCurrentVersion(streamId));

        List<StoredAircraftEvent> stream = eventStore.loadStream(streamId);
        assertEquals(2, stream.size());
        assertEquals(AircraftEventTypes.AIRCRAFT_REGISTERED, stream.get(0).getEventType());
        assertEquals(AircraftEventTypes.AIRCRAFT_RESERVED, stream.get(1).getEventType());
    }

    @Test
    @DisplayName("Enforces optimistic concurrency control via unique (stream_id, version) constraint")
    void rejectsStaleExpectedVersionWithConcurrencyException() {
        String streamId = "CS-ES2";

        eventStore.appendEvent(
                streamId, 0L, AircraftEventTypes.AIRCRAFT_REGISTERED, 1,
                Map.of("status", "AVAILABLE"),
                "saga-010", "admin");

        assertThrows(ConcurrencyException.class, () ->
                eventStore.appendEvent(
                        streamId, 0L, AircraftEventTypes.AIRCRAFT_RESERVED, 1,
                        Map.of("flightDesignator", "TP202-20261229"),
                        "saga-011", "flight-planner"));
    }

    @Test
    @DisplayName("Rejects an expected version ahead of the stream, so no gaps are created")
    void rejectsExpectedVersionAheadOfStream() {
        String streamId = "CS-ES4";

        assertThrows(ConcurrencyException.class, () ->
                eventStore.appendEvent(
                        streamId, 5L, AircraftEventTypes.AIRCRAFT_RESERVED, 1,
                        Map.of("flightDesignator", "TP303-20261229"),
                        "saga-020", "flight-planner"));
        assertEquals(0L, eventStore.getCurrentVersion(streamId));
    }

    @Test
    @DisplayName("Supports temporal queries and snapshot interval checks for Group 5 (N=10)")
    void supportsSnapshotsAndTemporalStreamQueries() {
        String streamId = "CS-ES3";
        Instant t1 = Instant.parse("2026-12-13T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-13T11:00:00Z");
        Instant t3 = Instant.parse("2026-12-13T12:00:00Z");

        eventStore.appendEvent(streamId, 0L, AircraftEventTypes.AIRCRAFT_REGISTERED, 1, Map.of("status", "AVAILABLE"), "c1", "admin", t1);
        eventStore.appendEvent(streamId, 1L, AircraftEventTypes.AIRCRAFT_GROUNDED, 1, Map.of("reason", "Check A"), "c2", "tech", t2);
        eventStore.appendEvent(streamId, 2L, AircraftEventTypes.AIRCRAFT_RETURNED_TO_SERVICE, 1, Map.of("status", "AVAILABLE"), "c3", "tech", t3);

        List<StoredAircraftEvent> untilT2 = eventStore.loadStreamUntil(streamId, t2);
        assertEquals(2, untilT2.size());
        assertEquals(AircraftEventTypes.AIRCRAFT_GROUNDED, untilT2.get(1).getEventType());

        assertEquals(10, eventStore.getSnapshotInterval());
        assertFalse(eventStore.shouldTakeSnapshot(9));
        assertTrue(eventStore.shouldTakeSnapshot(10));
        assertTrue(eventStore.shouldTakeSnapshot(20));

        eventStore.saveSnapshot(streamId, 2L, Map.of("status", "INACTIVE"), t2);
        var latestSnap = eventStore.loadLatestSnapshot(streamId);
        assertTrue(latestSnap.isPresent());
        assertEquals(2L, latestSnap.get().getVersion());

        List<StoredAircraftEvent> afterSnap = eventStore.loadStreamAfterVersion(streamId, 2L);
        assertEquals(1, afterSnap.size());
        assertEquals(AircraftEventTypes.AIRCRAFT_RETURNED_TO_SERVICE, afterSnap.get(0).getEventType());
    }
}
