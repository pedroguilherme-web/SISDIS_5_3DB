package aisafe.aircrafts.cqrs.projections;

import aisafe.aircrafts.cqrs.events.AircraftRegisteredEvent;
import aisafe.aircrafts.cqrs.events.AircraftRemovedEvent;
import aisafe.aircrafts.cqrs.events.AircraftStatusChangedEvent;
import aisafe.aircrafts.cqrs.events.AircraftUpdatedEvent;
import aisafe.maintenance.cqrs.events.MaintenanceCanceledEvent;
import aisafe.maintenance.cqrs.events.MaintenanceCompletedEvent;
import aisafe.maintenance.cqrs.events.MaintenanceScheduledEvent;
import aisafe.shared.domain.events.FlightCompletedEvent;
import aisafe.shared.infrastructure.messaging.RabbitMQConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Map;

/**
 * Keeps the fleet read model ({@code aircraft_read_model}) up to date from events.
 *
 * <p>Events arrive in two ways: the instance that wrote the change applies it right after the commit
 * ({@link #apply}), and the other replicas get it from their own RabbitMQ queue ({@link #onMessage}).
 * The instance that wrote the event ignores its own copy from the broker.</p>
 *
 * <p>Every handler is idempotent: pending maintenances are kept as a set of record ids and completed flights
 * by flight id, so a message delivered twice does not count twice.</p>
 */
@Component
public class AircraftProjectionListener {

    private static final Logger log = LoggerFactory.getLogger(AircraftProjectionListener.class);

    private static final Map<String, Class<?>> EVENT_TYPES = Map.of(
            RabbitMQConfig.ROUTING_KEY_AIRCRAFT_REGISTERED, AircraftRegisteredEvent.class,
            RabbitMQConfig.ROUTING_KEY_AIRCRAFT_UPDATED, AircraftUpdatedEvent.class,
            RabbitMQConfig.ROUTING_KEY_AIRCRAFT_STATUS_CHANGED, AircraftStatusChangedEvent.class,
            RabbitMQConfig.ROUTING_KEY_AIRCRAFT_REMOVED, AircraftRemovedEvent.class,
            RabbitMQConfig.ROUTING_KEY_MAINTENANCE_SCHEDULED, MaintenanceScheduledEvent.class,
            RabbitMQConfig.ROUTING_KEY_MAINTENANCE_COMPLETED, MaintenanceCompletedEvent.class,
            RabbitMQConfig.ROUTING_KEY_MAINTENANCE_CANCELED, MaintenanceCanceledEvent.class,
            RabbitMQConfig.ROUTING_KEY_FLIGHT_COMPLETED, FlightCompletedEvent.class);

    private final AircraftReadModelRepository readModelRepository;
    private final ObjectMapper objectMapper = RabbitMQConfig.eventObjectMapper();

    @Value("${aisafe.messaging.instance-id:aircraft-maintenance}")
    private String instanceId = "aircraft-maintenance";

    @Autowired
    public AircraftProjectionListener(AircraftReadModelRepository readModelRepository) {
        this.readModelRepository = readModelRepository;
    }

    /** Messages from this instance's projections queue (one queue per replica). */
    @RabbitListener(queues = "#{cqrsProjectionsQueue.name}")
    @Transactional
    public void onMessage(Message message) {
        String routingKey = message.getMessageProperties().getReceivedRoutingKey();
        Object source = message.getMessageProperties().getHeader(RabbitMQConfig.HEADER_SOURCE_INSTANCE);
        if (instanceId.equals(source)) {
            log.debug("Skipping {} from this instance, already applied after the commit", routingKey);
            return;
        }
        Class<?> type = EVENT_TYPES.get(routingKey);
        if (type == null) {
            log.debug("Ignoring message with routing key {}", routingKey);
            return;
        }
        Object event;
        try {
            event = objectMapper.readValue(message.getBody(), type);
        } catch (IOException e) {
            // Goes to the dead letter queue instead of being retried forever.
            throw new AmqpRejectAndDontRequeueException("Malformed " + routingKey + " message: " + e.getMessage(), e);
        }
        log.info("CQRS projection: {} received from {}", routingKey, source != null ? source : "another service");
        dispatch(routingKey, event);
    }

    /** Applies an event written by this instance, right after its transaction committed. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void apply(String routingKey, Object event) {
        dispatch(routingKey, event);
    }

    private void dispatch(String routingKey, Object event) {
        switch (event) {
            case AircraftRegisteredEvent e -> onAircraftRegistered(e);
            case AircraftUpdatedEvent e -> onAircraftUpdated(e);
            case AircraftStatusChangedEvent e -> onAircraftStatusChanged(e);
            case AircraftRemovedEvent e -> onAircraftRemoved(e);
            case MaintenanceScheduledEvent e -> onMaintenanceScheduled(e);
            case MaintenanceCompletedEvent e -> onMaintenanceCompleted(e);
            case MaintenanceCanceledEvent e -> onMaintenanceCanceled(e);
            case FlightCompletedEvent e -> onFlightCompleted(e);
            default -> log.debug("No projection for {}", routingKey);
        }
    }

    @Transactional
    public void onAircraftRegistered(AircraftRegisteredEvent event) {
        log.info("CQRS projection: aircraft {} registered", event.getRegistrationNumber());
        AircraftReadModel model = readModelRepository.findByRegistrationNumber(event.getRegistrationNumber())
                .orElse(new AircraftReadModel(
                        event.getRegistrationNumber(),
                        event.getModelName(),
                        event.getStatus(),
                        event.getSeatCapacity(),
                        event.getRange()
                ));
        model.setModelName(event.getModelName());
        model.setStatus(event.getStatus());
        model.setSeatCapacity(event.getSeatCapacity());
        model.setRange(event.getRange());
        model.recalculateReadinessStatus();
        readModelRepository.save(model);
    }

    @Transactional
    public void onAircraftUpdated(AircraftUpdatedEvent event) {
        log.info("CQRS projection: aircraft {} updated", event.getRegistrationNumber());
        AircraftReadModel model = findOrCreate(event.getRegistrationNumber(), event.getStatus());
        if (event.getModelName() != null) {
            model.setModelName(event.getModelName());
        }
        if (event.getStatus() != null) {
            model.setStatus(event.getStatus());
        }
        if (event.getSeatCapacity() != null) {
            model.setSeatCapacity(event.getSeatCapacity());
        }
        if (event.getRange() != null) {
            model.setRange(event.getRange());
        }
        model.recalculateReadinessStatus();
        readModelRepository.save(model);
    }

    @Transactional
    public void onAircraftStatusChanged(AircraftStatusChangedEvent event) {
        log.info("CQRS projection: aircraft {} status changed to {}", event.getRegistrationNumber(), event.getNewStatus());
        AircraftReadModel model = findOrCreate(event.getRegistrationNumber(), event.getNewStatus());
        model.setStatus(event.getNewStatus());
        model.recalculateReadinessStatus();
        readModelRepository.save(model);
    }

    @Transactional
    public void onAircraftRemoved(AircraftRemovedEvent event) {
        log.info("CQRS projection: aircraft {} removed", event.getRegistrationNumber());
        readModelRepository.findByRegistrationNumber(event.getRegistrationNumber())
                .ifPresent(readModelRepository::delete);
    }

    @Transactional
    public void onMaintenanceScheduled(MaintenanceScheduledEvent event) {
        log.info("CQRS projection: maintenance {} scheduled for {}", event.getRecordId(), event.getRegistrationNumber());
        AircraftReadModel model = findOrCreate(event.getRegistrationNumber(), "AVAILABLE");
        if (!model.addPendingMaintenance(event.getRecordId())) {
            log.info("Maintenance {} was already pending, duplicate ignored", event.getRecordId());
        }
        model.recalculateReadinessStatus();
        readModelRepository.save(model);
    }

    @Transactional
    public void onMaintenanceCompleted(MaintenanceCompletedEvent event) {
        log.info("CQRS projection: maintenance {} completed for {}", event.getRecordId(), event.getRegistrationNumber());
        removePending(event.getRegistrationNumber(), event.getRecordId());
    }

    @Transactional
    public void onMaintenanceCanceled(MaintenanceCanceledEvent event) {
        log.info("CQRS projection: maintenance {} canceled for {}", event.getRecordId(), event.getRegistrationNumber());
        removePending(event.getRegistrationNumber(), event.getRecordId());
    }

    @Transactional
    public void onFlightCompleted(FlightCompletedEvent event) {
        log.info("CQRS projection: flight {} completed by {}, {} h",
                event.getFlightId(), event.getAircraftRegistration(), event.getFlightDurationHours());
        if (event.getAircraftRegistration() == null) {
            throw new AmqpRejectAndDontRequeueException("flight.completed without aircraft registration");
        }
        AircraftReadModel model = findOrCreate(event.getAircraftRegistration().toUpperCase(), "AVAILABLE");
        if (!model.addFlightHours(event.getFlightId(), event.getFlightDurationHours())) {
            log.info("Flight {} was already counted, duplicate ignored", event.getFlightId());
            return;
        }
        model.recalculateReadinessStatus();
        readModelRepository.save(model);
    }

    private void removePending(String registration, String recordId) {
        readModelRepository.findByRegistrationNumber(registration).ifPresent(model -> {
            model.removePendingMaintenance(recordId);
            model.recalculateReadinessStatus();
            readModelRepository.save(model);
        });
    }

    private AircraftReadModel findOrCreate(String registration, String status) {
        return readModelRepository.findByRegistrationNumber(registration)
                .orElseGet(() -> new AircraftReadModel(registration, "Unknown", status, 0.0, 0));
    }
}
