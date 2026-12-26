package aisafe.aircrafts.eventsourcing;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Converts the payload of one event type from one schema version to the next.
 *
 * <p>Events are never rewritten in the store. When the schema of an event changes, the new code
 * writes the new version, and an upcaster turns old payloads into the new shape when they are read.
 * Upcasters are chained: v1 to v2, then v2 to v3, and so on.</p>
 */
public interface EventUpcaster {

    /** Event type this upcaster handles, e.g. {@code AircraftUpdated}. */
    String eventType();

    /** Schema version it reads. It produces {@code fromVersion() + 1}. */
    int fromVersion();

    /** Payload in the next schema version. */
    JsonNode upcast(JsonNode payload);
}
