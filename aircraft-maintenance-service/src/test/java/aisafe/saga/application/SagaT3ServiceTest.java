package aisafe.saga.application;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.Manufacturer;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.aircrafts.eventsourcing.AircraftEventStore;
import aisafe.aircrafts.eventsourcing.AircraftEventTypes;
import aisafe.aircrafts.eventsourcing.AircraftEventUpcasters;
import aisafe.aircrafts.eventsourcing.AircraftHistory;
import aisafe.aircrafts.eventsourcing.StoredAircraftEvent;
import aisafe.maintenance.domain.MaintenanceRecord;
import aisafe.maintenance.domain.MaintenanceRecordRepository;
import aisafe.maintenance.domain.MaintenanceStatus;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Command;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Compensation;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Response;
import aisafe.saga.infrastructure.persistence.AircraftReservationJpaEntity;
import aisafe.saga.infrastructure.persistence.AircraftReservationRepository;
import aisafe.saga.infrastructure.persistence.SagaT3InboxRepository;
import aisafe.shared.domain.PaginatedResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("jpa")
@Import({AircraftEventStore.class, AircraftEventUpcasters.class, AircraftHistory.class})
@DisplayName("SagaT3Service Tests (SFO Saga step T3)")
class SagaT3ServiceTest {

    @Autowired
    private AircraftReservationRepository reservations;
    @Autowired
    private SagaT3InboxRepository inbox;
    @Autowired
    private AircraftHistory history;
    @Autowired
    private AircraftEventStore eventStore;

    private AircraftRepository aircraftRepository;
    private final List<MaintenanceRecord> maintenance = new ArrayList<>();
    private SagaT3Service service;
    private Aircraft aircraft;

    @BeforeEach
    void setUp() {
        AircraftModel model = new AircraftModel("A320", Manufacturer.AIRBUS, 26730.0, 6150.0, 833.0, null, 180);
        aircraft = new Aircraft(AircraftStatus.AVAILABLE, LocalDate.of(2020, 1, 1), model,
                new RegistrationNumber("CS-TQA"), 150, 5000.0, List.of("WiFi"));
        aircraftRepository = mock(AircraftRepository.class);
        when(aircraftRepository.findByRegistrationNumber(any())).thenAnswer(inv ->
                ((RegistrationNumber) inv.getArgument(0)).getNumber().equals("CS-TQA") ? Optional.of(aircraft) : Optional.empty());
        MaintenanceRecordRepository maintenanceRepository = mock(MaintenanceRecordRepository.class);
        when(maintenanceRepository.findByAircraftRegistration(any(), anyInt(), anyInt()))
                .thenAnswer(inv -> new PaginatedResult<>(List.copyOf(maintenance), maintenance.size()));
        service = new SagaT3Service(aircraftRepository, maintenanceRepository, reservations, inbox, history, 35);
    }

    private static OffsetDateTime t(String time) {
        return OffsetDateTime.parse("2026-12-29T" + time + ":00Z");
    }

    private static T3Command command(String messageId, String sagaId, String departure, String arrival) {
        return new T3Command(messageId, sagaId, "TP" + sagaId.hashCode() % 9000 + "-20261229", "op-" + sagaId,
                "CS-TQA", t(departure), t(arrival), "planner");
    }

    @Test
    @DisplayName("Reserves an available aircraft and records AircraftReserved with the principal")
    void reservesAircraft() {
        T3Response response = service.process(command("m1", "saga-1", "08:00", "10:00"), "trace-1");

        assertEquals("COMPLETED", response.status());
        assertEquals("T3", response.step());
        assertEquals("m1", response.correlationId());
        assertNotNull(response.reservationId());
        assertEquals(1, reservations.count());
        StoredAircraftEvent last = eventStore.loadStream("CS-TQA").getLast();
        assertEquals(AircraftEventTypes.AIRCRAFT_RESERVED, last.getEventType());
        assertEquals("planner", last.getPrincipal());
    }

    @Test
    @DisplayName("Rejects a departure 34 min after the previous arrival and accepts one 35 min after (turnaround)")
    void enforcesTurnaroundOf35Minutes() {
        service.process(command("m1", "saga-1", "08:00", "10:00"), "t");

        T3Response tooSoon = service.process(command("m2", "saga-2", "10:34", "12:00"), "t");
        T3Response justInTime = service.process(command("m3", "saga-3", "10:35", "12:00"), "t");

        assertEquals("REJECTED", tooSoon.status());
        assertEquals("TURNAROUND_CONFLICT", tooSoon.reasonCode());
        assertEquals("COMPLETED", justInTime.status());
    }

    @Test
    @DisplayName("Rejects an arrival that leaves less than 35 min before the next departure")
    void enforcesTurnaroundBeforeNextOperation() {
        service.process(command("m1", "saga-1", "12:00", "14:00"), "t");

        T3Response response = service.process(command("m2", "saga-2", "09:00", "11:30"), "t");

        assertEquals("TURNAROUND_CONFLICT", response.reasonCode());
    }

    @Test
    @DisplayName("Two sagas for overlapping windows never both succeed")
    void overlappingSagasNeverBothSucceed() {
        T3Response first = service.process(command("m1", "saga-1", "08:00", "10:00"), "t");
        T3Response second = service.process(command("m2", "saga-2", "09:00", "11:00"), "t");

        assertEquals("COMPLETED", first.status());
        assertEquals("REJECTED", second.status());
        assertEquals(1, reservations.findByAircraftRegistrationOrderByDepartureAtAsc("CS-TQA").stream()
                .filter(r -> r.getStatus() == AircraftReservationJpaEntity.Status.ACTIVE).count());
    }

    @Test
    @DisplayName("Rejects when a planned maintenance overlaps the window")
    void rejectsMaintenanceDue() {
        MaintenanceRecord aCheck = mock(MaintenanceRecord.class);
        when(aCheck.getStatus()).thenReturn(MaintenanceStatus.PLANNED);
        when(aCheck.getStartDate()).thenReturn(LocalDateTime.parse("2026-12-29T09:00:00"));
        when(aCheck.getExpectedDuration()).thenReturn(120);
        when(aCheck.getDescription()).thenReturn("A-Check");
        maintenance.add(aCheck);

        T3Response response = service.process(command("m1", "saga-1", "08:00", "10:00"), "t");

        assertEquals("REJECTED", response.status());
        assertEquals("MAINTENANCE_DUE", response.reasonCode());
    }

    @Test
    @DisplayName("Rejects an aircraft that is not AVAILABLE or does not exist")
    void rejectsUnavailableOrUnknownAircraft() {
        aircraft.changeStatus(AircraftStatus.UNDER_MAINTENANCE);
        assertEquals("AIRCRAFT_NOT_AVAILABLE", service.process(command("m1", "saga-1", "08:00", "10:00"), "t").reasonCode());

        T3Command unknown = new T3Command("m2", "saga-2", "TP1-20261229", "op", "CS-ZZZ", t("08:00"), t("10:00"), null);
        assertEquals("AIRCRAFT_NOT_FOUND", service.process(unknown, "t").reasonCode());
    }

    @Test
    @DisplayName("A duplicated command returns the same reply and does not reserve twice (idempotency)")
    void duplicatedCommandIsIdempotent() {
        T3Command command = command("m1", "saga-1", "08:00", "10:00");

        T3Response first = service.process(command, "t");
        long eventsAfterFirst = eventStore.getCurrentVersion("CS-TQA");
        T3Response again = service.process(command, "t");

        assertEquals(first, again);
        assertEquals(1, reservations.count());
        assertEquals(eventsAfterFirst, eventStore.getCurrentVersion("CS-TQA"));
    }

    @Test
    @DisplayName("Compensation releases the reservation once and frees the window")
    void compensationReleasesReservation() {
        service.process(command("m1", "saga-1", "08:00", "10:00"), "t");
        T3Compensation compensation = new T3Compensation("c1", "m1", "saga-1", "TP1-20261229", "CS-TQA");

        T3Response released = service.compensate(compensation, "t");
        T3Response again = service.compensate(compensation, "t");
        T3Response other = service.process(command("m2", "saga-2", "08:30", "10:00"), "t");

        assertEquals("COMPENSATED", released.status());
        assertEquals(released, again);
        assertEquals(AircraftEventTypes.RESERVATION_RELEASED, eventStore.loadStream("CS-TQA").stream()
                .filter(e -> e.getEventType().startsWith("Reservation")).findFirst().orElseThrow().getEventType());
        assertEquals("COMPLETED", other.status());
    }

    @Test
    @DisplayName("A command that arrives after its saga was compensated is rejected (no orphan reservation)")
    void commandAfterCompensationIsRejected() {
        service.compensate(new T3Compensation("c1", null, "saga-1", "TP1-20261229", "CS-TQA"), "t");

        T3Response response = service.process(command("m1", "saga-1", "08:00", "10:00"), "t");

        assertEquals("SAGA_ALREADY_COMPENSATED", response.reasonCode());
        assertEquals(0, reservations.count());
    }

    @Test
    @DisplayName("Refuses a malformed command so it goes to the dead letter queue")
    void refusesMalformedCommand() {
        assertThrows(IllegalArgumentException.class, () -> service.process(
                new T3Command("m1", "saga-1", "TP1", "op", "CS-TQA", t("10:00"), t("09:00"), null), "t"));
    }

    @Test
    @DisplayName("A reservation appended with a stale stream version fails (another replica reserved first)")
    void staleStreamVersionIsRefused() {
        history.startStreamIfMissing(aircraft);
        long versionSeenBeforeChecks = history.currentVersion("CS-TQA");
        // Another replica reserves meanwhile:
        service.process(command("m1", "saga-1", "08:00", "10:00"), "t");

        assertThrows(aisafe.shared.domain.ConcurrencyException.class, () -> history.recordReservation("CS-TQA",
                new aisafe.aircrafts.eventsourcing.ReservationEventPayload("r2", "saga-2", "TP2", null, null, null),
                "planner", versionSeenBeforeChecks));
    }
}
