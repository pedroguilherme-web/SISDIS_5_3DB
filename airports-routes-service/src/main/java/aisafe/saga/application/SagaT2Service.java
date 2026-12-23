package aisafe.saga.application;

import aisafe.airports.domain.*;
import aisafe.routes.domain.Route;
import aisafe.routes.domain.RouteRepository;
import aisafe.routes.domain.RouteStatus;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Command;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Compensation;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Response;
import aisafe.saga.infrastructure.persistence.DepartureSlotJpaEntity;
import aisafe.saga.infrastructure.persistence.DepartureSlotRepository;
import aisafe.saga.infrastructure.persistence.SagaT2InboxJpaEntity;
import aisafe.saga.infrastructure.persistence.SagaT2InboxRepository;
import aisafe.saga.infrastructure.persistence.SagaT2CompensationInboxJpaEntity;
import aisafe.saga.infrastructure.persistence.SagaT2CompensationInboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

@Service
public class SagaT2Service {

    private static final Logger log = LoggerFactory.getLogger(SagaT2Service.class);

    private final RouteRepository routeRepository;
    private final AirportRepository airportRepository;
    private final AircraftCertificationRepository certificationRepository;
    private final DepartureSlotRepository departureSlotRepository;
    private final SagaT2InboxRepository inboxRepository;
    private final SagaT2CompensationInboxRepository compensationInboxRepository;
    private final ObjectMapper objectMapper;
    private final int departureSlotCapacity;

    public SagaT2Service(RouteRepository routeRepository,
                         AirportRepository airportRepository,
                         AircraftCertificationRepository certificationRepository,
                         DepartureSlotRepository departureSlotRepository,
                         SagaT2InboxRepository inboxRepository,
                         SagaT2CompensationInboxRepository compensationInboxRepository,
                         ObjectMapper objectMapper,
                         @Value("${aisafe.saga.departure-slot.capacity:10}") int departureSlotCapacity) {
        this.routeRepository = routeRepository;
        this.airportRepository = airportRepository;
        this.certificationRepository = certificationRepository;
        this.departureSlotRepository = departureSlotRepository;
        this.inboxRepository = inboxRepository;
        this.compensationInboxRepository = compensationInboxRepository;
        this.objectMapper = objectMapper;
        this.departureSlotCapacity = departureSlotCapacity;
    }

    @Transactional
    public T2Response process(T2Command command) {
        return process(command, null);
    }

    @Transactional
    public T2Response process(T2Command command, String traceId) {
        withTraceContext(command.sagaId(), traceId);
        try {
            if (command.messageId() == null || command.messageId().isBlank()) {
                throw new IllegalArgumentException("messageId is required");
            }

            var existing = inboxRepository.findById(command.messageId());
            if (existing.isPresent()) {
                log.info("Returning idempotent T2 result messageId={} sagaId={}", command.messageId(), command.sagaId());
                return readResponse(existing.get().getResultJson());
            }

            var compensation = compensationInboxRepository.findBySagaId(command.sagaId());
            if (compensation.isPresent()) {
                T2Response alreadyCompensated = reject(command, "SAGA_ALREADY_COMPENSATED",
                        "T2 compensation was recorded before the reservation command",
                        currentTraceId());
                inboxRepository.save(new SagaT2InboxJpaEntity(
                        command.messageId(), command.sagaId(), flightDesignator(command),
                        alreadyCompensated.status(), writeResponse(alreadyCompensated)));
                log.warn("T2 command ignored because compensation already exists sagaId={} messageId={} flight={}",
                        command.sagaId(), command.messageId(), flightDesignator(command));
                return alreadyCompensated;
            }

            T2Response response = validateAndReserve(command);
            inboxRepository.save(new SagaT2InboxJpaEntity(
                    command.messageId(),
                    command.sagaId(),
                    flightDesignator(command),
                    response.status(),
                    writeResponse(response)));
            return response;
        } finally {
            MDC.clear();
        }
    }

    private T2Response validateAndReserve(T2Command command) {
        validateRequired(command);

        String origin = command.originIataCode().trim().toUpperCase();
        String destination = command.destinationIataCode().trim().toUpperCase();
        String model = command.aircraftModelName().trim();

        var route = routeRepository.findByOriginAndDestination(new IataCode(origin), new IataCode(destination));
        if (route.isEmpty() || route.get().getStatus() != RouteStatus.ACTIVE) {
            return reject(command, "ROUTE_NOT_ACTIVE", "Origin/destination route does not exist or is not active", currentTraceId());
        }

        var originAirport = airportRepository.findByIataCode(new IataCode(origin));
        var destinationAirport = airportRepository.findByIataCode(new IataCode(destination));
        if (originAirport.isEmpty() || destinationAirport.isEmpty()) {
            return reject(command, "AIRPORT_NOT_FOUND", "Origin or destination airport was not found", currentTraceId());
        }
        if (originAirport.get().getStatus() != AirportStatus.OPERATIONAL
                || destinationAirport.get().getStatus() != AirportStatus.OPERATIONAL) {
            return reject(command, "AIRPORT_NOT_OPERATIONAL", "Origin or destination airport is not operational", currentTraceId());
        }

        var modelName = new ModelName(model);
        if (!certificationRepository.existsByAirportCodeAndAircraftModelName(new IataCode(origin), modelName)
                || !certificationRepository.existsByAirportCodeAndAircraftModelName(new IataCode(destination), modelName)) {
            return reject(command, "AIRCRAFT_NOT_CERTIFIED", "Both airports must certify the aircraft model", currentTraceId());
        }

        int requiredRunway = command.minimumRunwayLengthMeters();
        int originLongest = originAirport.get().getRunways().stream()
                .mapToInt(Runway::getLength).max().orElse(0);
        int destinationLongest = destinationAirport.get().getRunways().stream()
                .mapToInt(Runway::getLength).max().orElse(0);
        if (originLongest < requiredRunway || destinationLongest < requiredRunway) {
            return reject(command, "RUNWAY_TOO_SHORT",
                    "Required runway length is " + requiredRunway + "m; origin longest runway is "
                            + originLongest + "m and destination longest runway is "
                            + destinationLongest + "m", currentTraceId());
        }

        OffsetDateTime departureHour = command.departureDateTime().truncatedTo(ChronoUnit.HOURS);
        var slot = departureSlotRepository.findLocked(origin, departureHour)
                .orElseGet(() -> new DepartureSlotJpaEntity(origin, departureHour, departureSlotCapacity));

        if (slot.getReservedCount() >= slot.getCapacity()) {
            return reject(command, "DEPARTURE_SLOT_FULL",
                    "Departure capacity is full for " + origin + " at " + departureHour, currentTraceId());
        }

        slot.setReservedCount(slot.getReservedCount() + 1);
        departureSlotRepository.save(slot);

        log.info("T2 approved messageId={} sagaId={} flight={} origin={} departureHour={} reserved={}",
                command.messageId(), command.sagaId(), flightDesignator(command), origin,
                departureHour, slot.getReservedCount());
        return success(command);
    }

    @Transactional
    public T2Response compensate(T2Compensation compensation) {
        return compensate(compensation, null);
    }

    @Transactional
    public T2Response compensate(T2Compensation compensation, String traceId) {
        withTraceContext(compensation.sagaId(), traceId);
        try {
            String sagaId = compensation.sagaId() == null ? "" : compensation.sagaId();
            String correlationId = compensation.correlationId() == null
                    ? compensation.messageId() : compensation.correlationId();
            String compensationKey = compensation.messageId() == null || compensation.messageId().isBlank()
                    ? (correlationId == null || correlationId.isBlank() ? sagaId : correlationId)
                    : compensation.messageId();

            var duplicate = compensationInboxRepository.findById(compensationKey);
            if (duplicate.isPresent()) {
                log.info("Returning duplicate T2 compensation compensationId={} sagaId={}",
                        compensationKey, sagaId);
                return readResponse(duplicate.get().getResultJson());
            }

            T2Response response;
            var existing = inboxRepository.findById(
                    correlationId == null || correlationId.isBlank() ? sagaId : correlationId);
            if (existing.isEmpty()) {
                existing = inboxRepository.findBySagaId(sagaId);
            }

            if (existing.isPresent() && "REJECTED".equals(existing.get().getStatus())) {
                response = compensatedResponse(compensation, correlationId,
                        "T2 already rejected; no departure slot was reserved",
                        "NO_RESERVATION_TO_RELEASE", currentTraceId());
            } else if (existing.isPresent() && existing.get().getCompensatedAt() != null) {
                response = compensatedResponse(compensation, correlationId,
                        "Departure slot already released", "ALREADY_COMPENSATED", currentTraceId());
            } else if (existing.isPresent() && compensation.originIataCode() != null
                    && compensation.departureDateTime() != null) {
                String origin = compensation.originIataCode().trim().toUpperCase();
                OffsetDateTime departureHour = compensation.departureDateTime().truncatedTo(ChronoUnit.HOURS);
                var slot = departureSlotRepository.findLocked(origin, departureHour);
                if (slot.isPresent() && slot.get().getReservedCount() > 0) {
                    slot.get().setReservedCount(slot.get().getReservedCount() - 1);
                    departureSlotRepository.save(slot.get());
                }
                existing.get().setStatus("COMPENSATED");
                existing.get().setCompensatedAt(OffsetDateTime.now());
                inboxRepository.save(existing.get());
                response = compensatedResponse(compensation, correlationId,
                        "Departure slot released", null, currentTraceId());
            } else {
                response = compensatedResponse(compensation, correlationId,
                        "Compensation recorded before T2 reservation", "OUT_OF_ORDER", currentTraceId());
            }

            compensationInboxRepository.save(new SagaT2CompensationInboxJpaEntity(
                    compensationKey, sagaId, correlationId, "COMPENSATED", writeResponse(response)));
            log.info("T2 compensated messageId={} sagaId={} flight={}",
                    compensation.messageId(), compensation.sagaId(), compensation.flightDesignator());
            return response;
        } finally {
            MDC.clear();
        }
    }

    private void validateRequired(T2Command command) {
        if (command.sagaId() == null || command.sagaId().isBlank()) throw new IllegalArgumentException("sagaId is required");
        if (originIata(command) == null) throw new IllegalArgumentException("originIataCode is required");
        if (destinationIata(command) == null) throw new IllegalArgumentException("destinationIataCode is required");
        if (command.aircraftModelName() == null || command.aircraftModelName().isBlank()) throw new IllegalArgumentException("aircraftModelName is required");
        if (command.minimumRunwayLengthMeters() == null || command.minimumRunwayLengthMeters() <= 0) throw new IllegalArgumentException("minimumRunwayLengthMeters must be positive");
        if (command.departureDateTime() == null) throw new IllegalArgumentException("departureDateTime is required");
    }

    private String flightDesignator(T2Command command) {
        if (command.flightDesignator() != null && !command.flightDesignator().isBlank()) return command.flightDesignator();
        return command.operationId();
    }

    private String originIata(T2Command command) {
        return command.originIataCode() == null || command.originIataCode().isBlank() ? null : command.originIataCode();
    }

    private String destinationIata(T2Command command) {
        return command.destinationIataCode() == null || command.destinationIataCode().isBlank() ? null : command.destinationIataCode();
    }

    private T2Response success(T2Command command) {
        return new T2Response(command.messageId(), command.messageId(), command.sagaId(),
                flightDesignator(command), currentTraceId(),
                "T2", "COMPLETED", null, null, command.departureDateTime(),
                command.originIataCode().trim().toUpperCase(),
                command.destinationIataCode().trim().toUpperCase());
    }

    private T2Response reject(T2Command command, String code, String reason, String traceId) {
        log.warn("T2 rejected messageId={} sagaId={} flight={} code={} reason={}",
                command.messageId(), command.sagaId(), flightDesignator(command), code, reason);
        return new T2Response(command.messageId(), command.messageId(), command.sagaId(),
                flightDesignator(command), traceId,
                "T2", "REJECTED", code, reason, command.departureDateTime(),
                command.originIataCode().trim().toUpperCase(),
                command.destinationIataCode().trim().toUpperCase());
    }

    private T2Response compensatedResponse(T2Compensation compensation, String correlationId,
                                           String reason, String reasonCode, String traceId) {
        return new T2Response(
                compensation.messageId(),
                correlationId,
                compensation.sagaId(),
                compensation.flightDesignator(),
                traceId,
                "T2",
                "COMPENSATED",
                reasonCode,
                reason,
                compensation.departureDateTime(),
                compensation.originIataCode(),
                null);
    }

    private void withTraceContext(String sagaId, String traceId) {
        String effectiveTraceId = traceId == null || traceId.isBlank()
                ? java.util.UUID.randomUUID().toString().replace("-", "")
                : traceId;
        MDC.put("traceId", effectiveTraceId);
        MDC.put("sagaId", sagaId == null ? "" : sagaId);
    }

    private String currentTraceId() {
        String traceId = MDC.get("traceId");
        return traceId == null ? java.util.UUID.randomUUID().toString().replace("-", "") : traceId;
    }

    private String writeResponse(T2Response response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not serialize T2 response", exception);
        }
    }

    private T2Response readResponse(String json) {
        try {
            return objectMapper.readValue(json, T2Response.class);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not deserialize T2 inbox result", exception);
        }
    }
}
