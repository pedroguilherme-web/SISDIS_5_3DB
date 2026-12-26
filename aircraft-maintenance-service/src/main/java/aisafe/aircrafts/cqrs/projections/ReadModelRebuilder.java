package aisafe.aircrafts.cqrs.projections;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.maintenance.domain.MaintenanceRecord;
import aisafe.maintenance.domain.MaintenanceRecordRepository;
import aisafe.maintenance.domain.MaintenanceStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Fills the read model from this instance's own write database when the instance starts
 * (after the seed data). From then on it is kept up to date by events.
 */
@Component
public class ReadModelRebuilder {

    private static final Logger log = LoggerFactory.getLogger(ReadModelRebuilder.class);
    private static final int PAGE_SIZE = 200;

    private final AircraftRepository aircraftRepository;
    private final MaintenanceRecordRepository recordRepository;
    private final AircraftReadModelRepository readModelRepository;

    public ReadModelRebuilder(AircraftRepository aircraftRepository,
                              MaintenanceRecordRepository recordRepository,
                              AircraftReadModelRepository readModelRepository) {
        this.aircraftRepository = aircraftRepository;
        this.recordRepository = recordRepository;
        this.readModelRepository = readModelRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void rebuild() {
        for (Aircraft aircraft : aircraftRepository.findAll()) {
            String reg = aircraft.getRegistrationNumber().getNumber();
            AircraftReadModel model = readModelRepository.findByRegistrationNumber(reg)
                    .orElseGet(() -> new AircraftReadModel(reg, null, null, 0.0, 0));
            model.setModelName(aircraft.getModel() != null ? aircraft.getModel().getModelName() : "Unknown");
            model.setStatus(aircraft.getStatus() != null ? aircraft.getStatus().name() : "AVAILABLE");
            model.setSeatCapacity(aircraft.getSeatCapacity());
            model.setRange(aircraft.getRange());
            model.recalculateReadinessStatus();
            readModelRepository.save(model);
        }
        int pending = 0;
        for (MaintenanceStatus status : List.of(MaintenanceStatus.PLANNED, MaintenanceStatus.IN_PROGRESS)) {
            for (int page = 0; page < 1000; page++) {
                List<MaintenanceRecord> records = recordRepository.findByStatus(status, page, PAGE_SIZE).data();
                for (MaintenanceRecord record : records) {
                    readModelRepository.findByRegistrationNumber(record.getAircraftRegistration().getNumber())
                            .ifPresent(model -> {
                                model.addPendingMaintenance(record.getRecordId().toString());
                                model.recalculateReadinessStatus();
                                readModelRepository.save(model);
                            });
                    pending++;
                }
                if (records.size() < PAGE_SIZE) {
                    break;
                }
            }
        }
        log.info("CQRS read model rebuilt from the local database: {} aircraft, {} pending maintenances",
                readModelRepository.count(), pending);
    }
}
