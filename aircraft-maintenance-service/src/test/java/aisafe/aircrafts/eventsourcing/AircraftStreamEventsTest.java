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
@Import({AircraftEventStore.class, AircraftEventUpcasters.class, AircraftHistory.class})
@DisplayName("Aircraft stream: grounding, removal and maintenance events")
class AircraftStreamEventsTest {

    @Autowired
    private AircraftHistory history;

    private Aircraft aircraft(String registration) {
        AircraftModel model = new AircraftModel("A320", Manufacturer.AIRBUS, 26730.0, 6150.0, 833.0, null, 180);
        return new Aircraft(AircraftStatus.AVAILABLE, LocalDate.of(2020, 1, 1), model,
                new RegistrationNumber(registration), 150, 5000.0, List.of("WiFi"));
    }

    private List<String> types(String registration) {
        return history.events(registration).stream().map(AircraftEventView::eventType).toList();
    }

    @Test
    @DisplayName("Going to INACTIVE is AircraftGrounded and coming back is AircraftReturnedToService")
    void groundedAndReturnedToService() {
        Aircraft aircraft = aircraft("CS-GRA");
        history.recordRegistration(aircraft);

        aircraft.changeStatus(AircraftStatus.INACTIVE);
        history.recordChange(aircraft, AircraftStatus.AVAILABLE);
        aircraft.changeStatus(AircraftStatus.AVAILABLE);
        history.recordChange(aircraft, AircraftStatus.INACTIVE);
        aircraft.changeStatus(AircraftStatus.UNDER_MAINTENANCE);
        history.recordChange(aircraft, AircraftStatus.AVAILABLE);

        assertEquals(List.of("AircraftRegistered", "AircraftGrounded", "AircraftReturnedToService", "AircraftUpdated"),
                types("CS-GRA"));
        assertEquals("UNDER_MAINTENANCE", history.rebuild("CS-GRA").orElseThrow().status());
    }

    @Test
    @DisplayName("Removal is the last event and the rebuilt state is REMOVED")
    void removal() {
        Aircraft aircraft = aircraft("CS-GRB");

        history.recordRemoval(aircraft);

        assertEquals(List.of("AircraftRegistered", "AircraftRemoved"), types("CS-GRB"));
        assertEquals(AircraftState.REMOVED, history.rebuild("CS-GRB").orElseThrow().status());
    }

    @Test
    @DisplayName("Maintenance events are in the stream and do not change the aircraft state")
    void maintenanceEvents() {
        Aircraft aircraft = aircraft("CS-GRC");
        history.recordRegistration(aircraft);

        history.recordMaintenanceChange("CS-GRC", AircraftEventTypes.MAINTENANCE_RECORDED,
                new MaintenanceEventPayload("rec-1", "PLANNED", "2030-01-01T08:00", 120, "A check"));
        history.recordMaintenanceChange("CS-GRC", AircraftEventTypes.MAINTENANCE_COMPLETED,
                new MaintenanceEventPayload("rec-1", "COMPLETED", "2030-01-01T08:00", 120, "A check"));

        assertEquals(List.of("AircraftRegistered", "MaintenanceRecorded", "MaintenanceCompleted"), types("CS-GRC"));
        assertEquals("rec-1", history.events("CS-GRC").get(1).payload().get("recordId"));
        assertEquals("AVAILABLE", history.rebuild("CS-GRC").orElseThrow().status());
    }
}
