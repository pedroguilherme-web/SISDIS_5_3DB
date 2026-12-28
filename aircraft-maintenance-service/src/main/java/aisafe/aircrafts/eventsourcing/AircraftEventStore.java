package aisafe.aircrafts.eventsourcing;

import aisafe.shared.domain.ConcurrencyException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Append-only Event Store for aircraft aggregate streams with optimistic concurrency control
 * and periodic snapshot persistence.
 */
@Service
public class AircraftEventStore {

    public static final int DEFAULT_SNAPSHOT_INTERVAL = 10;

    private final StoredAircraftEventRepository eventRepository;
    private final AircraftSnapshotRepository snapshotRepository;
    private final ObjectMapper objectMapper;
    private final int snapshotInterval;

    @Autowired
    public AircraftEventStore(
            StoredAircraftEventRepository eventRepository,
            AircraftSnapshotRepository snapshotRepository,
            @Value("${aisafe.eventsourcing.snapshot-interval:10}") int snapshotInterval) {
        this.eventRepository = eventRepository;
        this.snapshotRepository = snapshotRepository;
        this.snapshotInterval = snapshotInterval > 0 ? snapshotInterval : DEFAULT_SNAPSHOT_INTERVAL;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.findAndRegisterModules();
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Transactional
    public StoredAircraftEvent appendEvent(String streamId,
                                           long expectedVersion,
                                           String eventType,
                                           int schemaVersion,
                                           Object payload,
                                           String correlationId,
                                           String principal) {
        return appendEvent(streamId, expectedVersion, eventType, schemaVersion, payload, correlationId, principal, Instant.now());
    }

    @Transactional
    public StoredAircraftEvent appendEvent(String streamId,
                                           long expectedVersion,
                                           String eventType,
                                           int schemaVersion,
                                           Object payload,
                                           String correlationId,
                                           String principal,
                                           Instant occurredAt) {
        if (streamId == null || streamId.isBlank()) {
            throw new IllegalArgumentException("Stream ID must not be empty.");
        }
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("Expected stream version must not be negative.");
        }

        // The unique constraint only catches a version already taken; this also rejects
        // an expected version ahead of the stream, which would leave a gap.
        if (getCurrentVersion(streamId) != expectedVersion) {
            throw new ConcurrencyException("Optimistic concurrency conflict on aircraft stream '" + streamId
                    + "' for expected version " + expectedVersion + ".");
        }

        String serializedPayload = serialize(payload);
        long nextVersion = expectedVersion + 1;

        StoredAircraftEvent event = new StoredAircraftEvent(
                streamId,
                nextVersion,
                eventType,
                schemaVersion,
                serializedPayload,
                correlationId,
                principal,
                occurredAt
        );

        try {
            return eventRepository.saveAndFlush(event);
        } catch (DataIntegrityViolationException ex) {
            throw new ConcurrencyException("Optimistic concurrency conflict on aircraft stream '" + streamId
                    + "' for expected version " + expectedVersion + ".");
        }
    }

    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadStream(String streamId) {
        return eventRepository.findByStreamIdOrderByVersionAsc(streamId);
    }

    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadStreamAfterVersion(String streamId, long afterVersion) {
        return eventRepository.findByStreamIdAndVersionGreaterThanOrderByVersionAsc(streamId, afterVersion);
    }

    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadStreamUntil(String streamId, Instant at) {
        return eventRepository.findByStreamIdAndOccurredAtLessThanEqualOrderByVersionAsc(streamId, at);
    }

    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadStreamAfterVersionUntil(String streamId, long afterVersion, Instant at) {
        return eventRepository.findByStreamIdAndVersionGreaterThanAndOccurredAtLessThanEqualOrderByVersionAsc(
                streamId, afterVersion, at);
    }

    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadAllEvents() {
        return eventRepository.findAllByOrderByOccurredAtAscVersionAsc();
    }

    /** Events of all streams that happened at or after the instant, oldest first (at most 500). */
    @Transactional(readOnly = true)
    public List<StoredAircraftEvent> loadAllEventsFrom(Instant from) {
        return eventRepository.findTop500ByOccurredAtGreaterThanEqualOrderByOccurredAtAscVersionAsc(from);
    }

    @Transactional(readOnly = true)
    public long getCurrentVersion(String streamId) {
        return eventRepository.findTopByStreamIdOrderByVersionDesc(streamId)
                .map(StoredAircraftEvent::getVersion)
                .orElse(0L);
    }

    public boolean shouldTakeSnapshot(long version) {
        return version > 0 && version % snapshotInterval == 0;
    }

    public int getSnapshotInterval() {
        return snapshotInterval;
    }

    @Transactional
    public AircraftSnapshotEntity saveSnapshot(String streamId, long version, Object statePayload, Instant createdAt) {
        String json = serialize(statePayload);
        AircraftSnapshotEntity snapshot = new AircraftSnapshotEntity(streamId, version, json, createdAt);
        return snapshotRepository.saveAndFlush(snapshot);
    }

    @Transactional(readOnly = true)
    public Optional<AircraftSnapshotEntity> loadLatestSnapshot(String streamId) {
        return snapshotRepository.findTopByStreamIdOrderByVersionDesc(streamId);
    }

    @Transactional(readOnly = true)
    public Optional<AircraftSnapshotEntity> loadLatestSnapshotAtOrBefore(String streamId, Instant at) {
        return snapshotRepository.findTopByStreamIdAndCreatedAtLessThanEqualOrderByVersionDesc(streamId, at);
    }

    public <T> T deserialize(String json, Class<T> targetType) {
        try {
            return objectMapper.readValue(json, targetType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize event store payload to " + targetType.getSimpleName(), ex);
        }
    }

    public <T> T treeToValue(JsonNode node, Class<T> targetType) {
        try {
            return objectMapper.treeToValue(node, targetType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to read event store payload as " + targetType.getSimpleName(), ex);
        }
    }

    /** JSON object as a plain map (for the web layer). */
    @SuppressWarnings("unchecked")
    public java.util.Map<String, Object> toMap(JsonNode node) {
        return objectMapper.convertValue(node, java.util.Map.class);
    }

    /** Payload as a JSON tree, for showing it without knowing its Java type. */
    public JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to read event store payload", ex);
        }
    }

    private String serialize(Object payload) {
        if (payload instanceof String str) {
            return str;
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize event store payload", ex);
        }
    }
}
