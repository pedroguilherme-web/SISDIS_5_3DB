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

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("jpa")
@Import({AircraftEventStore.class, AircraftHistory.class})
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
}
