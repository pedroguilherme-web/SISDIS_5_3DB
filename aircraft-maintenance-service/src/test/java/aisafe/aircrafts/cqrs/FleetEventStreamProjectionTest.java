package aisafe.aircrafts.cqrs;

import aisafe.aircrafts.cqrs.projections.AircraftReadModel;
import aisafe.aircrafts.cqrs.projections.AircraftReadModelRepository;
import aisafe.aircrafts.cqrs.projections.FleetEventStreamProjection;
import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.Manufacturer;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.aircrafts.eventsourcing.AircraftEventStore;
import aisafe.aircrafts.eventsourcing.AircraftEventTypes;
import aisafe.aircrafts.eventsourcing.AircraftEventUpcasters;
import aisafe.aircrafts.eventsourcing.AircraftHistory;
import aisafe.aircrafts.eventsourcing.MaintenanceEventPayload;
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
@Import({AircraftEventStore.class, AircraftEventUpcasters.class, AircraftHistory.class, FleetEventStreamProjection.class})
@DisplayName("Fleet read model fed by the event store")
class FleetEventStreamProjectionTest {

    @Autowired
    private AircraftHistory history;

    @Autowired
    private FleetEventStreamProjection projection;

    @Autowired
    private AircraftReadModelRepository readModels;

    private Aircraft aircraft(String registration) {
        AircraftModel model = new AircraftModel("A320", Manufacturer.AIRBUS, 26730.0, 6150.0, 833.0, null, 180);
        return new Aircraft(AircraftStatus.AVAILABLE, LocalDate.of(2020, 1, 1), model,
                new RegistrationNumber(registration), 150, 5000.0, List.of("WiFi"));
    }

    private void someHistory() {
        Aircraft a = aircraft("CS-PRA");
        history.recordRegistration(a);
        history.recordMaintenanceChange("CS-PRA", AircraftEventTypes.MAINTENANCE_RECORDED,
                new MaintenanceEventPayload("rec-1", "PLANNED", "2030-01-01T08:00", 60, "check"));
        Aircraft b = aircraft("CS-PRB");
        history.recordRegistration(b);
        b.changeStatus(AircraftStatus.INACTIVE);
        history.recordChange(b, AircraftStatus.AVAILABLE);
        Aircraft c = aircraft("CS-PRC");
        history.recordRegistration(c);
        history.recordRemoval(c);
    }

    @Test
    @DisplayName("Catch-up applies the events: status, pending maintenance and removals")
    void catchUpAppliesEvents() {
        someHistory();

        projection.catchUp();

        AircraftReadModel a = readModels.findByRegistrationNumber("CS-PRA").orElseThrow();
        assertEquals(1, a.getPendingMaintenanceCount());
        assertEquals("MAINTENANCE_DUE", a.getReadinessStatus());
        assertEquals(2L, a.getStreamVersion());
        assertEquals("GROUNDED", readModels.findByRegistrationNumber("CS-PRB").orElseThrow().getReadinessStatus());
        assertTrue(readModels.findByRegistrationNumber("CS-PRC").isEmpty());
    }

    @Test
    @DisplayName("Running the projection again changes nothing (idempotent)")
    void catchUpIsIdempotent() {
        someHistory();
        projection.catchUp();

        assertEquals(0, projection.catchUp());
        assertEquals(1, readModels.findByRegistrationNumber("CS-PRA").orElseThrow().getPendingMaintenanceCount());
    }

    @Test
    @DisplayName("Rebuild from scratch replays all events and keeps the flight hours")
    void rebuildFromScratch() {
        someHistory();
        projection.catchUp();
        AircraftReadModel a = readModels.findByRegistrationNumber("CS-PRA").orElseThrow();
        a.addFlightHours("flight-1", 3.5);
        a.setStatus("WRONG");
        readModels.save(a);

        FleetEventStreamProjection.RebuildResult result = projection.rebuildFromScratch();

        AircraftReadModel rebuilt = readModels.findByRegistrationNumber("CS-PRA").orElseThrow();
        assertEquals("AVAILABLE", rebuilt.getStatus());
        assertEquals(3.5, rebuilt.getTotalOperationalHours());
        assertEquals(2, result.aircraft());
        assertTrue(result.eventsReplayed() >= 6);
    }
}
