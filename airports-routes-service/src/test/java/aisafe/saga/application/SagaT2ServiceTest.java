package aisafe.saga.application;

import aisafe.airports.domain.*;
import aisafe.routes.domain.Route;
import aisafe.routes.domain.RouteRepository;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Command;
import aisafe.saga.infrastructure.persistence.DepartureSlotJpaEntity;
import aisafe.saga.infrastructure.persistence.DepartureSlotRepository;
import aisafe.saga.infrastructure.persistence.SagaT2InboxRepository;
import aisafe.saga.infrastructure.persistence.SagaT2CompensationInboxJpaEntity;
import aisafe.saga.infrastructure.persistence.SagaT2CompensationInboxRepository;
import aisafe.saga.infrastructure.persistence.SagaT2InboxJpaEntity;
import aisafe.saga.infrastructure.messaging.SagaT2Messages.T2Compensation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SagaT2ServiceTest {

    private RouteRepository routeRepository;
    private AirportRepository airportRepository;
    private AircraftCertificationRepository certificationRepository;
    private DepartureSlotRepository slotRepository;
    private SagaT2InboxRepository inboxRepository;
    private SagaT2CompensationInboxRepository compensationInboxRepository;
    private SagaT2Service service;

    @BeforeEach
    void setUp() {
        routeRepository = mock(RouteRepository.class);
        airportRepository = mock(AirportRepository.class);
        certificationRepository = mock(AircraftCertificationRepository.class);
        slotRepository = mock(DepartureSlotRepository.class);
        inboxRepository = mock(SagaT2InboxRepository.class);
        compensationInboxRepository = mock(SagaT2CompensationInboxRepository.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new SagaT2Service(routeRepository, airportRepository, certificationRepository,
                slotRepository, inboxRepository, compensationInboxRepository, mapper, 10);
    }

    @Test
    void approvesAndReservesWhenRouteCertificationAndRunwaysAreValid() {
        T2Command command = command(2800);
        when(inboxRepository.findById(command.messageId())).thenReturn(Optional.empty());
        when(routeRepository.findByOriginAndDestination(any(IataCode.class), any(IataCode.class)))
                .thenReturn(Optional.of(new Route("OPO", "LIS", 60, 500.0, 100)));
        when(airportRepository.findByIataCode(new IataCode("OPO")))
                .thenReturn(Optional.of(airport("OPO", 3000)));
        when(airportRepository.findByIataCode(new IataCode("LIS")))
                .thenReturn(Optional.of(airport("LIS", 3500)));
        when(certificationRepository.existsByAirportCodeAndAircraftModelName(any(IataCode.class), any(ModelName.class)))
                .thenReturn(true);
        when(slotRepository.findLocked(eq("OPO"), any(OffsetDateTime.class)))
                .thenReturn(Optional.empty());

        var response = service.process(command);

        assertEquals("COMPLETED", response.status());
        assertEquals("TP1234-20261229", response.flightDesignator());
        assertEquals("saga-1", response.sagaId());
        assertEquals("msg-1", response.messageId());
        assertEquals("msg-1", response.correlationId());
        verify(slotRepository).save(any(DepartureSlotJpaEntity.class));
        verify(inboxRepository).save(argThat(inbox -> inbox.getStatus().equals("COMPLETED")));
    }

    @Test
    void rejectsWhenDestinationLongestRunwayIsTooShort() {
        T2Command command = command(3200);
        when(inboxRepository.findById(command.messageId())).thenReturn(Optional.empty());
        when(routeRepository.findByOriginAndDestination(any(IataCode.class), any(IataCode.class)))
                .thenReturn(Optional.of(new Route("OPO", "LIS", 60, 500.0, 100)));
        when(airportRepository.findByIataCode(new IataCode("OPO")))
                .thenReturn(Optional.of(airport("OPO", 3500)));
        when(airportRepository.findByIataCode(new IataCode("LIS")))
                .thenReturn(Optional.of(airport("LIS", 2800)));
        when(certificationRepository.existsByAirportCodeAndAircraftModelName(any(IataCode.class), any(ModelName.class)))
                .thenReturn(true);

        var response = service.process(command);

        assertEquals("REJECTED", response.status());
        assertEquals("RUNWAY_TOO_SHORT", response.reasonCode());
        assertEquals("saga-1", response.sagaId());
        assertEquals("msg-1", response.messageId());
        assertEquals("TP1234-20261229", response.flightDesignator());
        verify(slotRepository, never()).save(any(DepartureSlotJpaEntity.class));
    }

    @Test
    void duplicateMessageReturnsStoredResultWithoutReservingAgain() {
        T2Command command = command(2800);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        String result = "{\"messageId\":\"msg-1\",\"sagaId\":\"saga-1\",\"flightDesignator\":\"TP1234-20261229\",\"step\":\"T2\",\"status\":\"COMPLETED\",\"departureDateTime\":\"2026-12-29T10:00:00Z\",\"originIataCode\":\"OPO\",\"destinationIataCode\":\"LIS\"}";
        var inbox = mock(aisafe.saga.infrastructure.persistence.SagaT2InboxJpaEntity.class);
        when(inbox.getResultJson()).thenReturn(result);
        when(inboxRepository.findById(command.messageId())).thenReturn(Optional.of(inbox));

        var response = service.process(command);

        assertEquals("COMPLETED", response.status());
        verify(routeRepository, never()).findByOriginAndDestination(any(IataCode.class), any(IataCode.class));
        verify(slotRepository, never()).save(any(DepartureSlotJpaEntity.class));
    }

    @Test
    void compensationOutOfOrderDoesNotThrowAndIsRecorded() {
        T2Compensation compensation = compensation();
        when(compensationInboxRepository.findById("comp-1")).thenReturn(Optional.empty());
        when(inboxRepository.findById("msg-1")).thenReturn(Optional.empty());
        when(inboxRepository.findBySagaId("saga-1")).thenReturn(Optional.empty());

        var response = service.compensate(compensation);

        assertEquals("COMPENSATED", response.status());
        assertEquals("OUT_OF_ORDER", response.reasonCode());
        assertEquals("saga-1", response.sagaId());
        assertEquals("msg-1", response.correlationId());
        verify(slotRepository, never()).findLocked(anyString(), any(OffsetDateTime.class));
        verify(compensationInboxRepository).save(argThat(record ->
                "saga-1".equals(record.getSagaId()) && "comp-1".equals(record.getCompensationKey())));
    }

    @Test
    void compensationOfRejectedSagaHasNoSlotSideEffect() {
        T2Compensation compensation = compensation();
        var rejected = mock(SagaT2InboxJpaEntity.class);
        when(rejected.getStatus()).thenReturn("REJECTED");
        when(compensationInboxRepository.findById("comp-1")).thenReturn(Optional.empty());
        when(inboxRepository.findById("msg-1")).thenReturn(Optional.of(rejected));

        var response = service.compensate(compensation);

        assertEquals("COMPENSATED", response.status());
        assertEquals("NO_RESERVATION_TO_RELEASE", response.reasonCode());
        assertTrue(response.reason().contains("already rejected"));
        verify(slotRepository, never()).findLocked(anyString(), any(OffsetDateTime.class));
    }

    @Test
    void duplicateCompensationReturnsStoredResponseWithoutReleasingTwice() {
        T2Compensation compensation = compensation();
        String stored = "{\"messageId\":\"comp-1\",\"correlationId\":\"msg-1\",\"sagaId\":\"saga-1\"," +
                "\"flightDesignator\":\"TP1234-20261229\",\"traceId\":\"trace-1\",\"step\":\"T2\"," +
                "\"status\":\"COMPENSATED\",\"reason\":\"Departure slot released\"}";
        var compensationInbox = mock(SagaT2CompensationInboxJpaEntity.class);
        when(compensationInbox.getResultJson()).thenReturn(stored);
        when(compensationInboxRepository.findById("comp-1"))
                .thenReturn(Optional.of(compensationInbox));

        var response = service.compensate(compensation);

        assertEquals("COMPENSATED", response.status());
        assertEquals("msg-1", response.correlationId());
        verify(slotRepository, never()).findLocked(anyString(), any(OffsetDateTime.class));
        verify(inboxRepository, never()).findById(anyString());
    }

    @Test
    void commandAfterOutOfOrderCompensationIsRejectedWithoutReservation() {
        T2Command command = command(2800);
        var compensationInbox = mock(SagaT2CompensationInboxJpaEntity.class);
        when(compensationInbox.getStatus()).thenReturn("COMPENSATED");
        when(inboxRepository.findById(command.messageId())).thenReturn(Optional.empty());
        when(compensationInboxRepository.findBySagaId("saga-1"))
                .thenReturn(Optional.of(compensationInbox));

        var response = service.process(command);

        assertEquals("REJECTED", response.status());
        assertEquals("SAGA_ALREADY_COMPENSATED", response.reasonCode());
        assertEquals("saga-1", response.sagaId());
        assertEquals("msg-1", response.messageId());
        assertEquals("TP1234-20261229", response.flightDesignator());
        verify(routeRepository, never()).findByOriginAndDestination(any(IataCode.class), any(IataCode.class));
        verify(slotRepository, never()).save(any(DepartureSlotJpaEntity.class));
    }

    private T2Command command(int requiredRunway) {
        return new T2Command(
                "msg-1", "saga-1", "TP1234-20261229", null,
                "OPO", "LIS", "A320", requiredRunway,
                OffsetDateTime.parse("2026-12-29T10:15:00Z"));
    }

    private Airport airport(String code, int longestRunway) {
        return new Airport(code, "Airport " + code, "City", "PT", "Europe", "Europe/Lisbon",
                41.0, -8.0, List.of(new Runway("RWY", longestRunway, "090/270")));
    }

    private T2Compensation compensation() {
        return new T2Compensation(
                "comp-1", "msg-1", "saga-1", "TP1234-20261229", "OPO",
                OffsetDateTime.parse("2026-12-29T10:15:00Z"));
    }
}
