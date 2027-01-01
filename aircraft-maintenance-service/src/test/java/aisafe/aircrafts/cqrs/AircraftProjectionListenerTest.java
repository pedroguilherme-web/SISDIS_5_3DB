package aisafe.aircrafts.cqrs;

import aisafe.aircrafts.cqrs.events.AircraftRegisteredEvent;
import aisafe.aircrafts.cqrs.events.AircraftRemovedEvent;
import aisafe.aircrafts.cqrs.events.AircraftUpdatedEvent;
import aisafe.maintenance.cqrs.events.MaintenanceCanceledEvent;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import aisafe.aircrafts.cqrs.events.AircraftStatusChangedEvent;
import aisafe.aircrafts.cqrs.projections.AircraftProjectionListener;
import aisafe.aircrafts.cqrs.projections.AircraftReadModel;
import aisafe.aircrafts.cqrs.projections.AircraftReadModelRepository;
import aisafe.maintenance.cqrs.events.MaintenanceCompletedEvent;
import aisafe.maintenance.cqrs.events.MaintenanceScheduledEvent;
import aisafe.shared.domain.events.FlightCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("AircraftProjectionListener Tests")
class AircraftProjectionListenerTest {

    private Map<String, AircraftReadModel> storage;
    private AircraftReadModelRepository repository;
    private AircraftProjectionListener listener;

    @BeforeEach
    void setUp() {
        storage = new HashMap<>();
        repository = (AircraftReadModelRepository) Proxy.newProxyInstance(
                AircraftReadModelRepository.class.getClassLoader(),
                new Class<?>[]{AircraftReadModelRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByRegistrationNumber".equals(name) || "findById".equals(name)) {
                        return Optional.ofNullable(storage.get(args[0]));
                    } else if ("save".equals(name)) {
                        AircraftReadModel rm = (AircraftReadModel) args[0];
                        storage.put(rm.getRegistrationNumber(), rm);
                        return rm;
                    } else if ("findAll".equals(name)) {
                        return new ArrayList<>(storage.values());
                    } else if ("count".equals(name)) {
                        return (long) storage.size();
                    } else if ("delete".equals(name)) {
                        storage.remove(((AircraftReadModel) args[0]).getRegistrationNumber());
                        return null;
                    } else if ("toString".equals(name)) {
                        return "FakeAircraftReadModelRepository";
                    }
                    return null;
                }
        );
        listener = new AircraftProjectionListener(repository);
    }

    @Test
    @DisplayName("Should project new read model on AircraftRegisteredEvent")
    void shouldProjectNewReadModelOnAircraftRegisteredEvent() {
        AircraftRegisteredEvent event = new AircraftRegisteredEvent(
                "CS-NEW", "Airbus A330", "AVAILABLE", 250, 6000.0, List.of("WIFI", "USB")
        );

        listener.onAircraftRegistered(event);

        AircraftReadModel saved = storage.get("CS-NEW");
        assertNotNull(saved);
        assertEquals("CS-NEW", saved.getRegistrationNumber());
        assertEquals("Airbus A330", saved.getModelName());
        assertEquals("READY_FOR_FLIGHT", saved.getReadinessStatus());
    }

    @Test
    @DisplayName("Should update status and recalculate readiness on AircraftStatusChangedEvent")
    void shouldUpdateStatusOnAircraftStatusChangedEvent() {
        AircraftReadModel model = new AircraftReadModel("CS-MOD", "Boeing 777", "AVAILABLE", 50.0, 0);
        storage.put("CS-MOD", model);

        AircraftStatusChangedEvent event = new AircraftStatusChangedEvent(
                "CS-MOD", "AVAILABLE", "UNDER_MAINTENANCE", "Scheduled overhaul"
        );

        listener.onAircraftStatusChanged(event);

        AircraftReadModel updated = storage.get("CS-MOD");
        assertEquals("UNDER_MAINTENANCE", updated.getStatus());
        assertEquals("UNDER_MAINTENANCE", updated.getReadinessStatus());
    }

    @Test
    @DisplayName("Should increment pending maintenance count on MaintenanceScheduledEvent")
    void shouldIncrementMaintenanceOnMaintenanceScheduledEvent() {
        AircraftReadModel model = new AircraftReadModel("CS-MNT", "Boeing 737", "AVAILABLE", 50.0, 0);
        storage.put("CS-MNT", model);

        MaintenanceScheduledEvent event = new MaintenanceScheduledEvent("rec-1", "CS-MNT", "2026-11-20T10:00:00", "A-Check");

        listener.onMaintenanceScheduled(event);

        AircraftReadModel updated = storage.get("CS-MNT");
        assertEquals(1, updated.getPendingMaintenanceCount());
        assertEquals("MAINTENANCE_DUE", updated.getReadinessStatus());
    }

    @Test
    @DisplayName("Should decrement pending maintenance count on MaintenanceCompletedEvent")
    void shouldDecrementMaintenanceOnMaintenanceCompletedEvent() {
        AircraftReadModel model = new AircraftReadModel("CS-MNT", "Boeing 737", "AVAILABLE", 50.0, 0);
        storage.put("CS-MNT", model);
        listener.onMaintenanceScheduled(new MaintenanceScheduledEvent("rec-1", "CS-MNT", "2026-11-20T10:00:00", "A-Check"));

        MaintenanceCompletedEvent event = new MaintenanceCompletedEvent("rec-1", "CS-MNT", "2026-11-20T15:00:00", BigDecimal.valueOf(1500.0), "Repaired engine");

        listener.onMaintenanceCompleted(event);

        AircraftReadModel updated = storage.get("CS-MNT");
        assertEquals(0, updated.getPendingMaintenanceCount());
        assertEquals("READY_FOR_FLIGHT", updated.getReadinessStatus());
    }

    @Test
    @DisplayName("Should add flight hours on FlightCompletedEvent")
    void shouldAddFlightHoursOnFlightCompletedEvent() {
        AircraftReadModel model = new AircraftReadModel("CS-FLT", "Airbus A320", "AVAILABLE", 995.0, 0);
        storage.put("CS-FLT", model);

        FlightCompletedEvent event = new FlightCompletedEvent(
                "FL-1234", "CS-FLT", 10.0
        );

        listener.onFlightCompleted(event);

        AircraftReadModel updated = storage.get("CS-FLT");
        assertEquals(1005.0, updated.getTotalOperationalHours());
    }

    @Test
    @DisplayName("Same maintenance delivered twice counts once")
    void duplicateMaintenanceScheduledCountsOnce() {
        storage.put("CS-DUP", new AircraftReadModel("CS-DUP", "Boeing 737", "AVAILABLE", 0.0, 0));
        MaintenanceScheduledEvent event = new MaintenanceScheduledEvent("rec-9", "CS-DUP", "2026-12-01T10:00:00", "A-Check");

        listener.onMaintenanceScheduled(event);
        listener.onMaintenanceScheduled(event);

        assertEquals(1, storage.get("CS-DUP").getPendingMaintenanceCount());
    }

    @Test
    @DisplayName("Canceled maintenance is no longer pending")
    void canceledMaintenanceIsNoLongerPending() {
        storage.put("CS-CAN", new AircraftReadModel("CS-CAN", "Boeing 737", "AVAILABLE", 0.0, 0));
        listener.onMaintenanceScheduled(new MaintenanceScheduledEvent("rec-a", "CS-CAN", "2026-12-01T10:00:00", "A-Check"));
        listener.onMaintenanceScheduled(new MaintenanceScheduledEvent("rec-b", "CS-CAN", "2026-12-02T10:00:00", "B-Check"));

        listener.onMaintenanceCanceled(new MaintenanceCanceledEvent("rec-a", "CS-CAN", "Deleted"));

        assertEquals(1, storage.get("CS-CAN").getPendingMaintenanceCount());
        assertEquals("MAINTENANCE_DUE", storage.get("CS-CAN").getReadinessStatus());
    }

    @Test
    @DisplayName("Same flight completed twice adds the hours once")
    void duplicateFlightCompletedAddsHoursOnce() {
        storage.put("CS-FL2", new AircraftReadModel("CS-FL2", "Airbus A320", "AVAILABLE", 100.0, 0));
        FlightCompletedEvent event = new FlightCompletedEvent("FL-1", "CS-FL2", 2.5);

        listener.onFlightCompleted(event);
        listener.onFlightCompleted(event);

        assertEquals(102.5, storage.get("CS-FL2").getTotalOperationalHours());
    }

    @Test
    @DisplayName("Updated event overwrites model, seats and range")
    void updatedEventOverwritesSnapshot() {
        storage.put("CS-UPD", new AircraftReadModel("CS-UPD", "Boeing 737", "AVAILABLE", 150, 5000.0));

        listener.onAircraftUpdated(new AircraftUpdatedEvent("CS-UPD", "Airbus A321", "INACTIVE", 200, 7000.0));

        AircraftReadModel updated = storage.get("CS-UPD");
        assertEquals("Airbus A321", updated.getModelName());
        assertEquals(200, updated.getSeatCapacity());
        assertEquals(7000.0, updated.getRange());
        assertEquals("GROUNDED", updated.getReadinessStatus());
    }

    @Test
    @DisplayName("Removed aircraft leaves the read model")
    void removedAircraftLeavesReadModel() {
        storage.put("CS-DEL", new AircraftReadModel("CS-DEL", "Boeing 737", "AVAILABLE", 150, 5000.0));

        listener.onAircraftRemoved(new AircraftRemovedEvent("CS-DEL"));

        assertFalse(storage.containsKey("CS-DEL"));
    }

    @Test
    @DisplayName("flight.completed from Flight Operations (plain JSON, no type header) is projected")
    void flightCompletedFromFlightOperationsIsProjected() {
        storage.put("CS-FOP", new AircraftReadModel("CS-FOP", "Airbus A320", "AVAILABLE", 10.0, 0));
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("flight.completed");
        props.setHeader("sourceInstance", "flight-operations-1");
        Message message = new Message(
                "{\"flightId\":\"F-77\",\"aircraftRegistration\":\"cs-fop\",\"flightDurationHours\":1.5}".getBytes(), props);

        listener.onMessage(message);

        assertEquals(11.5, storage.get("CS-FOP").getTotalOperationalHours());
    }

    @Test
    @DisplayName("A message sent by this same instance is skipped (already applied after the commit)")
    void ownMessageIsSkipped() {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("aircraft.registered");
        props.setHeader("sourceInstance", "aircraft-maintenance");
        Message message = new Message(
                "{\"registrationNumber\":\"CS-OWN\",\"modelName\":\"A320\",\"status\":\"AVAILABLE\"}".getBytes(), props);

        listener.onMessage(message);

        assertFalse(storage.containsKey("CS-OWN"));
    }

    @Test
    @DisplayName("A malformed message is rejected so it goes to the dead letter queue")
    void malformedMessageIsRejected() {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("maintenance.scheduled");
        Message message = new Message("not json".getBytes(), props);

        assertThrows(AmqpRejectAndDontRequeueException.class, () -> listener.onMessage(message));
    }
}
