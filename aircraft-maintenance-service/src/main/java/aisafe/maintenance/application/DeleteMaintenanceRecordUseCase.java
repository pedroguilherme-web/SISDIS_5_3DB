package aisafe.maintenance.application;

import aisafe.maintenance.cqrs.events.MaintenanceCanceledEvent;
import aisafe.maintenance.domain.MaintenanceStatus;
import aisafe.shared.infrastructure.messaging.DomainEventPublisher;
import aisafe.shared.infrastructure.messaging.RabbitMQConfig;
import org.springframework.beans.factory.annotation.Autowired;

import aisafe.shared.application.UseCase;
import aisafe.maintenance.domain.MaintenanceRecord;
import aisafe.maintenance.domain.MaintenanceRecordNotFoundException;
import aisafe.maintenance.domain.MaintenanceRecordRepository;

import java.util.UUID;

@UseCase
public class DeleteMaintenanceRecordUseCase {
    private final MaintenanceRecordRepository maintenanceRecordRepository;
    private DomainEventPublisher eventPublisher;

    public DeleteMaintenanceRecordUseCase(MaintenanceRecordRepository maintenanceRecordRepository) {
        this.maintenanceRecordRepository = maintenanceRecordRepository;
    }

    public void execute(UUID recordId) {
        MaintenanceRecord record = maintenanceRecordRepository.findByRecordId(recordId)
                .orElseThrow(() -> new MaintenanceRecordNotFoundException("Maintenance record not found with id: " + recordId));
        maintenanceRecordRepository.delete(record);

        boolean wasPending = record.getStatus() == MaintenanceStatus.PLANNED || record.getStatus() == MaintenanceStatus.IN_PROGRESS;
        if (eventPublisher != null && wasPending) {
            eventPublisher.publish(RabbitMQConfig.ROUTING_KEY_MAINTENANCE_CANCELED, new MaintenanceCanceledEvent(
                    record.getRecordId().toString(),
                    record.getAircraftRegistration().getNumber(),
                    "Deleted"
            ));
        }
    }

    @Autowired
    public void setEventPublisher(DomainEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }
}
