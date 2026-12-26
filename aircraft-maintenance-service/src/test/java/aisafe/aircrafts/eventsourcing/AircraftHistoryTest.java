package aisafe.aircrafts.eventsourcing;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.Manufacturer;
import aisafe.aircrafts.domain.RegistrationNumber;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("jpa")
@Import({AircraftEventStore.class, AircraftEventUpcasters.class, AircraftHistory.class})
@DisplayName("AircraftHistory Tests")
class AircraftHistoryTest {

    @Autowired
    private AircraftHistory history;

    @Autowired
    private AircraftEventStore eventStore;

    private Aircraft aircraft(String registration) {
        AircraftModel model = new AircraftModel("A320", Manufacturer.AIRBUS, 26730.0, 6150.0, 833.0, null, 180);
        return new Aircraft(AircraftStatus.AVAILABLE, LocalDate.of(2020, 1, 1), model,
                new RegistrationNumber(registration), 150, 5000.0, List.of("WiFi"));
    }

    @Test
    @DisplayName("Rebuilds the current state from the events")
    void rebuildsStateFromEvents() {
        Aircraft aircraft = aircraft("CS-HSA");
        history.recordRegistration(aircraft);
        aircraft.changeStatus(AircraftStatus.UNDER_MAINTENANCE);
        history.recordUpdate(aircraft);

        AircraftState state = history.rebuild("CS-HSA").orElseThrow();

        assertEquals(AircraftState.from(aircraft), state);
        assertEquals(2L, eventStore.getCurrentVersion("CS-HSA"));
    }

    @Test
    @DisplayName("Takes a snapshot at event 10 and replays only the later events on top of it")
    void snapshotsEveryTenEvents() {
        Aircraft aircraft = aircraft("CS-HSB");
        history.recordRegistration(aircraft);
        for (int i = 0; i < 11; i++) {
            aircraft.changeStatus(i % 2 == 0 ? AircraftStatus.INACTIVE : AircraftStatus.AVAILABLE);
            history.recordUpdate(aircraft);
        }

        assertEquals(10L, eventStore.loadLatestSnapshot("CS-HSB").orElseThrow().getVersion());
        assertEquals(12L, eventStore.getCurrentVersion("CS-HSB"));
        assertEquals(AircraftState.from(aircraft), history.rebuild("CS-HSB").orElseThrow());
    }

    @Test
    @DisplayName("Starts the stream only once for an aircraft that had no events")
    void startsMissingStreamOnce() {
        Aircraft aircraft = aircraft("CS-HSC");

        history.startStreamIfMissing(aircraft);
        history.startStreamIfMissing(aircraft);

        assertEquals(1L, eventStore.getCurrentVersion("CS-HSC"));
    }

    private AircraftState stateWith(String registration, String status) {
        return new AircraftState(registration, "A320", status, "2020-01-01", 150, 5000.0, List.of("WiFi"));
    }

    @Test
    @DisplayName("Returns the state at a past instant, with who changed it")
    void returnsStateAtPastInstant() {
        Instant t0 = Instant.parse("2026-12-01T08:00:00Z");
        eventStore.appendEvent("CS-HSD", 0, AircraftEventTypes.AIRCRAFT_REGISTERED, 1,
                stateWith("CS-HSD", "AVAILABLE"), "c1", "atcc", t0);
        eventStore.appendEvent("CS-HSD", 1, AircraftEventTypes.AIRCRAFT_UPDATED, 1,
                stateWith("CS-HSD", "UNDER_MAINTENANCE"), "c2", "technician", t0.plusSeconds(3600));

        AircraftStateAt before = history.stateAt("CS-HSD", t0.plusSeconds(60)).orElseThrow();
        AircraftStateAt after = history.stateAt("CS-HSD", t0.plusSeconds(7200)).orElseThrow();

        assertEquals("AVAILABLE", before.state().status());
        assertEquals(1L, before.version());
        assertEquals("atcc", before.lastPrincipal());
        assertEquals("UNDER_MAINTENANCE", after.state().status());
        assertEquals(2L, after.version());
        assertEquals("technician", after.lastPrincipal());
        assertTrue(history.stateAt("CS-HSD", t0.minusSeconds(1)).isEmpty());
    }

    @Test
    @DisplayName("Uses the snapshot taken before the instant and replays only the events after it")
    void stateAtUsesSnapshotBeforeInstant() {
        Instant t0 = Instant.parse("2026-12-02T08:00:00Z");
        for (int v = 0; v < 12; v++) {
            String status = v % 2 == 0 ? "AVAILABLE" : "INACTIVE";
            StoredAircraftEvent event = eventStore.appendEvent("CS-HSE", v,
                    v == 0 ? AircraftEventTypes.AIRCRAFT_REGISTERED : AircraftEventTypes.AIRCRAFT_UPDATED, 1,
                    stateWith("CS-HSE", status), "c" + v, "atcc", t0.plusSeconds(60L * v));
            if (eventStore.shouldTakeSnapshot(event.getVersion())) {
                eventStore.saveSnapshot("CS-HSE", event.getVersion(), stateWith("CS-HSE", status), event.getOccurredAt());
            }
        }

        AircraftStateAt atEvent11 = history.stateAt("CS-HSE", t0.plusSeconds(60L * 10)).orElseThrow();

        assertEquals(11L, atEvent11.version());
        assertEquals("AVAILABLE", atEvent11.state().status());
    }

    @Test
    @DisplayName("Lists every event of the stream as the audit trail")
    void listsEventsAsAuditTrail() {
        Aircraft aircraft = aircraft("CS-HSF");
        history.recordRegistration(aircraft);
        aircraft.changeStatus(AircraftStatus.INACTIVE);
        history.recordUpdate(aircraft);

        List<AircraftEventView> events = history.events("CS-HSF");

        assertEquals(2, events.size());
        assertEquals(AircraftEventTypes.AIRCRAFT_REGISTERED, events.get(0).eventType());
        assertEquals("system", events.get(1).principal());
        assertEquals("INACTIVE", events.get(1).payload().get("status").asText());
    }

    @Test
    @DisplayName("Rebuilds the state from an event stored in an old schema version")
    void rebuildsFromOldSchemaVersion() {
        EventUpcaster renameRange = new EventUpcaster() {
            public String eventType() { return AircraftEventTypes.AIRCRAFT_REGISTERED; }
            public int fromVersion() { return 0; }
            public com.fasterxml.jackson.databind.JsonNode upcast(com.fasterxml.jackson.databind.JsonNode payload) {
                com.fasterxml.jackson.databind.node.ObjectNode copy = payload.deepCopy();
                copy.set("range", copy.remove("maxRangeKm"));
                return copy;
            }
        };
        AircraftHistory withUpcaster = new AircraftHistory(eventStore, new AircraftEventUpcasters(List.of(renameRange)));
        String legacyPayload = "{\"registrationNumber\":\"CS-HSG\",\"modelName\":\"A320\",\"status\":\"AVAILABLE\","
                + "\"manufacturingDate\":\"2020-01-01\",\"seatCapacity\":150,\"maxRangeKm\":4800.0,\"features\":[]}";
        eventStore.appendEvent("CS-HSG", 0, AircraftEventTypes.AIRCRAFT_REGISTERED, 0, legacyPayload, "c1", "atcc");

        AircraftState state = withUpcaster.rebuild("CS-HSG").orElseThrow();

        assertEquals(4800.0, state.range());
    }
}
