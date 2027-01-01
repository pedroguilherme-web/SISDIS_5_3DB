package aisafe.saga.application;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.aircrafts.eventsourcing.AircraftHistory;
import aisafe.aircrafts.eventsourcing.ReservationEventPayload;
import aisafe.maintenance.domain.MaintenanceRecord;
import aisafe.maintenance.domain.MaintenanceRecordRepository;
import aisafe.maintenance.domain.MaintenanceStatus;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Command;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Compensation;
import aisafe.saga.infrastructure.messaging.SagaT3Messages.T3Response;
import aisafe.saga.infrastructure.persistence.AircraftReservationJpaEntity;
import aisafe.saga.infrastructure.persistence.AircraftReservationRepository;
import aisafe.saga.infrastructure.persistence.SagaT3InboxJpaEntity;
import aisafe.saga.infrastructure.persistence.SagaT3InboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Participant of step T3 of the SFO Saga: reserves an aircraft instance for the window of a flight.
 *
 * <p>T3 is a compensable transaction: its compensation releases the reservation.
 * Rules checked, in this order:</p>
 * <ol>
 *   <li>the aircraft exists and is AVAILABLE;</li>
 *   <li>no maintenance (PLANNED or IN_PROGRESS) overlaps the window;</li>
 *   <li>a minimum turnaround of {@code aisafe.saga.min-turnaround-minutes} (35 min for group 5) separates
 *       the window from every other active reservation of the same aircraft.</li>
 * </ol>
 *
 * <p>Countermeasures for the lack of isolation between sagas:</p>
 * <ul>
 *   <li><b>version check</b>: the AircraftReserved event is appended with the expected stream version, so two
 *       replicas reserving the same aircraft at the same time cannot both succeed; the loser's transaction rolls
 *       back and, when the message is retried, it re-reads the reservations and is rejected;</li>
 *   <li><b>re-reading values</b>: the turnaround and maintenance checks are done again inside the transaction
 *       that writes the reservation;</li>
 *   <li><b>idempotent inbox</b>: a message already processed gets the stored reply, and a command that arrives
 *       after the compensation of its saga is rejected instead of creating an orphan reservation.</li>
 * </ul>
 */
@Service
public class SagaT3Service {

    public static final String STEP = "T3";
    public static final String COMPLETED = "COMPLETED";
    public static final String REJECTED = "REJECTED";
    public static final String COMPENSATED = "COMPENSATED";

    private static final Logger log = LoggerFactory.getLogger(SagaT3Service.class);

    private final AircraftRepository aircraftRepository;
    private final MaintenanceRecordRepository maintenanceRecordRepository;
    private final AircraftReservationRepository reservationRepository;
    private final SagaT3InboxRepository inboxRepository;
    private final AircraftHistory history;
    private final Duration minTurnaround;
    private final ObjectMapper objectMapper;

    public SagaT3Service(AircraftRepository aircraftRepository,
                         MaintenanceRecordRepository maintenanceRecordRepository,
                         AircraftReservationRepository reservationRepository,
                         SagaT3InboxRepository inboxRepository,
                         AircraftHistory history,
                         @Value("${aisafe.saga.min-turnaround-minutes:35}") long minTurnaroundMinutes) {
        this.aircraftRepository = aircraftRepository;
        this.maintenanceRecordRepository = maintenanceRecordRepository;
        this.reservationRepository = reservationRepository;
        this.inboxRepository = inboxRepository;
        this.history = history;
        this.minTurnaround = Duration.ofMinutes(minTurnaroundMinutes);
        this.objectMapper = new ObjectMapper().findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public Duration getMinTurnaround() {
        return minTurnaround;
    }

    /** Handles a T3 command. A command already processed returns the stored reply. */
    @Transactional
    public T3Response process(T3Command command, String traceId) {
        validate(command);

        Optional<T3Response> previous = previousReply(command.messageId());
        if (previous.isPresent()) {
            log.info("T3 duplicate command {} of saga {}: returning the stored reply", command.messageId(), command.sagaId());
            return previous.get();
        }

        T3Response response = decide(command, traceId);
        store(command.messageId(), command.sagaId(), SagaT3InboxJpaEntity.COMMAND, response);
        log.info("T3 {} for saga {} aircraft {} {}..{} {}", response.status(), command.sagaId(),
                command.aircraftRegistration(), command.departureDateTime(), command.arrivalDateTime(),
                response.reasonCode() == null ? "" : response.reasonCode());
        return response;
    }

    /** Handles a T3 compensation: releases the reservation of the saga, once. */
    @Transactional
    public T3Response compensate(T3Compensation compensation, String traceId) {
        if (compensation == null || isBlank(compensation.messageId()) || isBlank(compensation.sagaId())) {
            throw new IllegalArgumentException("T3 compensation requires messageId and sagaId");
        }
        Optional<T3Response> previous = previousReply(compensation.messageId());
        if (previous.isPresent()) {
            log.info("T3 duplicate compensation {} of saga {}: returning the stored reply",
                    compensation.messageId(), compensation.sagaId());
            return previous.get();
        }

        Optional<AircraftReservationJpaEntity> reservation = reservationRepository
                .findFirstBySagaIdAndStatus(compensation.sagaId(), AircraftReservationJpaEntity.Status.ACTIVE);
        T3Response response;
        if (reservation.isPresent()) {
            AircraftReservationJpaEntity r = reservation.get();
            r.release();
            reservationRepository.save(r);
            history.recordReservationReleased(r.getAircraftRegistration(), payload(r, "Saga compensated"), "saga:" + compensation.sagaId());
            response = reply(compensation.messageId(), compensation.sagaId(), compensation.flightDesignator(), traceId,
                    COMPENSATED, null, "Reservation released", r.getAircraftRegistration(), r.getReservationId(),
                    r.getDepartureAt(), r.getArrivalAt());
        } else {
            // Nothing reserved (T3 was rejected or never ran): compensating is still a success.
            response = reply(compensation.messageId(), compensation.sagaId(), compensation.flightDesignator(), traceId,
                    COMPENSATED, "NOTHING_TO_RELEASE", "No active reservation for this saga",
                    compensation.aircraftRegistration(), null, null, null);
        }
        store(compensation.messageId(), compensation.sagaId(), SagaT3InboxJpaEntity.COMPENSATION, response);
        log.info("T3 COMPENSATED for saga {} {}", compensation.sagaId(), response.reasonCode() == null ? "" : response.reasonCode());
        return response;
    }

    private T3Response decide(T3Command c, String traceId) {
        Instant departure = c.departureDateTime().toInstant();
        Instant arrival = c.arrivalDateTime().toInstant();

        if (inboxRepository.existsBySagaIdAndKind(c.sagaId(), SagaT3InboxJpaEntity.COMPENSATION)) {
            return reject(c, traceId, "SAGA_ALREADY_COMPENSATED", "This saga was already compensated");
        }

        Optional<AircraftReservationJpaEntity> sameSaga = reservationRepository
                .findFirstBySagaIdAndStatus(c.sagaId(), AircraftReservationJpaEntity.Status.ACTIVE);
        if (sameSaga.isPresent()) {
            // Same saga, new messageId (e.g. the orchestrator resent after restarting): already reserved.
            AircraftReservationJpaEntity r = sameSaga.get();
            return reply(c.messageId(), c.sagaId(), c.flightDesignator(), traceId, COMPLETED, null, "Aircraft already reserved",
                    r.getAircraftRegistration(), r.getReservationId(), r.getDepartureAt(), r.getArrivalAt());
        }

        RegistrationNumber registration;
        try {
            registration = new RegistrationNumber(c.aircraftRegistration());
        } catch (RuntimeException ex) {
            return reject(c, traceId, "AIRCRAFT_NOT_FOUND", "Invalid aircraft registration " + c.aircraftRegistration());
        }
        Optional<Aircraft> aircraft = aircraftRepository.findByRegistrationNumber(registration);
        if (aircraft.isEmpty()) {
            return reject(c, traceId, "AIRCRAFT_NOT_FOUND", "Aircraft " + registration.getNumber() + " does not exist");
        }
        // Version check (countermeasure): read the stream version BEFORE checking the rules. The reservation is
        // appended with this expected version, so if another replica reserved this aircraft in the meantime the
        // append fails, the transaction rolls back and the retried message sees the other reservation.
        history.startStreamIfMissing(aircraft.get());
        long expectedVersion = history.currentVersion(registration.getNumber());

        if (aircraft.get().getStatus() != AircraftStatus.AVAILABLE) {
            return reject(c, traceId, "AIRCRAFT_NOT_AVAILABLE",
                    "Aircraft " + registration.getNumber() + " is " + aircraft.get().getStatus());
        }

        Optional<MaintenanceRecord> maintenance = maintenanceInWindow(registration, departure, arrival);
        if (maintenance.isPresent()) {
            return reject(c, traceId, "MAINTENANCE_DUE", "Maintenance '" + maintenance.get().getDescription()
                    + "' starting " + maintenance.get().getStartDate() + " overlaps the flight window");
        }

        List<AircraftReservationJpaEntity> conflicts = reservationRepository.findConflicting(
                registration.getNumber(), departure.minus(minTurnaround), arrival.plus(minTurnaround));
        if (!conflicts.isEmpty()) {
            AircraftReservationJpaEntity other = conflicts.get(0);
            return reject(c, traceId, "TURNAROUND_CONFLICT", "Aircraft " + registration.getNumber()
                    + " has operation " + other.getFlightDesignator() + " from " + other.getDepartureAt() + " to "
                    + other.getArrivalAt() + "; a minimum turnaround of " + minTurnaround.toMinutes() + " min is required");
        }

        AircraftReservationJpaEntity reservation = new AircraftReservationJpaEntity(UUID.randomUUID().toString(),
                c.sagaId(), c.flightDesignator(), registration.getNumber(), departure, arrival);
        reservationRepository.save(reservation);
        history.recordReservation(registration.getNumber(), payload(reservation, null),
                isBlank(c.requestedBy()) ? "saga:" + c.sagaId() : c.requestedBy(), expectedVersion);

        return reply(c.messageId(), c.sagaId(), c.flightDesignator(), traceId, COMPLETED, null, "Aircraft reserved",
                registration.getNumber(), reservation.getReservationId(), departure, arrival);
    }

    /** First PLANNED or IN_PROGRESS maintenance of the aircraft whose period overlaps the window. */
    private Optional<MaintenanceRecord> maintenanceInWindow(RegistrationNumber registration, Instant from, Instant to) {
        List<MaintenanceRecord> records = maintenanceRecordRepository.findByAircraftRegistration(registration, 0, 1000).data();
        return records.stream()
                .filter(r -> r.getStatus() == MaintenanceStatus.PLANNED || r.getStatus() == MaintenanceStatus.IN_PROGRESS)
                .filter(r -> {
                    Instant start = toInstant(r.getStartDate());
                    // expectedDuration is in minutes (assumption recorded in the ADR).
                    Instant end = start.plus(Duration.ofMinutes(r.getExpectedDuration()));
                    return start.isBefore(to) && end.isAfter(from);
                })
                .findFirst();
    }

    private static Instant toInstant(LocalDateTime dateTime) {
        return dateTime.toInstant(ZoneOffset.UTC);
    }

    private void validate(T3Command c) {
        if (c == null || isBlank(c.messageId()) || isBlank(c.sagaId()) || isBlank(c.aircraftRegistration())
                || c.departureDateTime() == null || c.arrivalDateTime() == null) {
            throw new IllegalArgumentException(
                    "T3 command requires messageId, sagaId, aircraftRegistration, departureDateTime and arrivalDateTime");
        }
        if (!c.arrivalDateTime().isAfter(c.departureDateTime())) {
            throw new IllegalArgumentException("arrivalDateTime must be after departureDateTime");
        }
    }

    private Optional<T3Response> previousReply(String messageId) {
        return inboxRepository.findById(messageId).map(entry -> read(entry.getResponseJson()));
    }

    private void store(String messageId, String sagaId, String kind, T3Response response) {
        inboxRepository.save(new SagaT3InboxJpaEntity(messageId, sagaId, kind, write(response)));
    }

    private T3Response reject(T3Command c, String traceId, String code, String reason) {
        return reply(c.messageId(), c.sagaId(), c.flightDesignator(), traceId, REJECTED, code, reason,
                c.aircraftRegistration(), null, c.departureDateTime().toInstant(), c.arrivalDateTime().toInstant());
    }

    private static T3Response reply(String correlationId, String sagaId, String flightDesignator, String traceId,
                                    String status, String code, String reason, String registration,
                                    String reservationId, Instant departure, Instant arrival) {
        return new T3Response(UUID.randomUUID().toString(), correlationId, sagaId, flightDesignator, traceId, STEP,
                status, code, reason, registration, reservationId,
                departure == null ? null : OffsetDateTime.ofInstant(departure, ZoneOffset.UTC),
                arrival == null ? null : OffsetDateTime.ofInstant(arrival, ZoneOffset.UTC));
    }

    private static ReservationEventPayload payload(AircraftReservationJpaEntity r, String reason) {
        return new ReservationEventPayload(r.getReservationId(), r.getSagaId(), r.getFlightDesignator(),
                r.getDepartureAt(), r.getArrivalAt(), reason);
    }

    private String write(T3Response response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not store the T3 reply", e);
        }
    }

    private T3Response read(String json) {
        try {
            return objectMapper.readValue(json, T3Response.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read the stored T3 reply", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
