package aisafe.aircrafts.cqrs.projections;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.eventsourcing.AircraftEventTypes;
import aisafe.aircrafts.eventsourcing.AircraftHistory;
import aisafe.aircrafts.eventsourcing.MaintenanceEventPayload;
import aisafe.maintenance.domain.MaintenanceRecord;
import aisafe.maintenance.domain.MaintenanceRecordRepository;
import aisafe.maintenance.domain.MaintenanceStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * When the instance starts: aircraft that have no event stream yet (seed data, aircraft created before
 * event sourcing) get their AircraftRegistered event and a MaintenanceRecorded event for each pending
 * maintenance. Then the fleet read model is brought up to date from the event store.
 */
@Component
public class ReadModelRebuilder {

    private static final Logger log = LoggerFactory.getLogger(ReadModelRebuilder.class);
    private static final int PAGE_SIZE = 200;

    private final AircraftRepository aircraftRepository;
    private final MaintenanceRecordRepository recordRepository;
    private final AircraftHistory history;
    private final FleetEventStreamProjection projection;
    private TransactionTemplate transactions;

    public ReadModelRebuilder(AircraftRepository aircraftRepository,
                              MaintenanceRecordRepository recordRepository,
                              AircraftHistory history,
                              FleetEventStreamProjection projection) {
        this.aircraftRepository = aircraftRepository;
        this.recordRepository = recordRepository;
        this.history = history;
        this.projection = projection;
    }

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void rebuild() {
        List<String> registrations = inTransaction(() -> aircraftRepository.findAll().stream()
                .map(a -> a.getRegistrationNumber().getNumber()).toList());
        int started = 0;
        for (String reg : registrations) {
            if (startStream(reg)) {
                started++;
            }
        }
        int applied = projection.catchUp();
        log.info("Fleet read model up to date from the event store: {} new streams, {} events applied", started, applied);
    }

    /** One transaction per aircraft: another replica may be starting the same stream at the same time. */
    private boolean startStream(String reg) {
        if (history.currentVersion(reg) > 0) {
            return false;
        }
        try {
            Runnable work = () -> {
                Aircraft aircraft = aircraftRepository.findByRegistrationNumber(new aisafe.aircrafts.domain.RegistrationNumber(reg))
                        .orElse(null);
                if (aircraft == null) {
                    return;
                }
                history.startStreamIfMissing(aircraft);
                for (MaintenanceRecord record : pendingRecords(aircraft)) {
                    history.recordMaintenanceChange(reg, AircraftEventTypes.MAINTENANCE_RECORDED,
                            new MaintenanceEventPayload(record.getRecordId().toString(), record.getStatus().name(),
                                    record.getStartDate() != null ? record.getStartDate().toString() : null,
                                    record.getExpectedDuration(), record.getDescription()));
                }
            };
            if (transactions != null) {
                transactions.executeWithoutResult(status -> work.run());
            } else {
                work.run();
            }
            return true;
        } catch (DataIntegrityViolationException | aisafe.shared.domain.ConcurrencyException e) {
            log.info("Stream of {} already started by another replica", reg);
            return false;
        }
    }

    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        return transactions != null ? transactions.execute(status -> work.get()) : work.get();
    }

    private List<MaintenanceRecord> pendingRecords(Aircraft aircraft) {
        java.util.ArrayList<MaintenanceRecord> pending = new java.util.ArrayList<>();
        for (MaintenanceStatus status : List.of(MaintenanceStatus.PLANNED, MaintenanceStatus.IN_PROGRESS)) {
            for (int page = 0; page < 1000; page++) {
                List<MaintenanceRecord> records = recordRepository.findByStatus(status, page, PAGE_SIZE).data();
                records.stream()
                        .filter(r -> r.getAircraftRegistration().equals(aircraft.getRegistrationNumber()))
                        .forEach(pending::add);
                if (records.size() < PAGE_SIZE) {
                    break;
                }
            }
        }
        return pending;
    }
}
