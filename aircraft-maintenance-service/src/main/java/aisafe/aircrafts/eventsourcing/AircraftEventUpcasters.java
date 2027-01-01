package aisafe.aircrafts.eventsourcing;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies the chain of {@link EventUpcaster}s to bring an old event payload to the current schema.
 */
@Component
public class AircraftEventUpcasters {

    /** Schema version written by the current code for every aircraft event. */
    public static final int CURRENT_SCHEMA_VERSION = 1;

    private final Map<String, EventUpcaster> byTypeAndVersion = new HashMap<>();

    @Autowired
    public AircraftEventUpcasters(ObjectProvider<EventUpcaster> upcasters) {
        this(upcasters.orderedStream().toList());
    }

    public AircraftEventUpcasters(List<EventUpcaster> upcasters) {
        for (EventUpcaster upcaster : upcasters) {
            String key = key(upcaster.eventType(), upcaster.fromVersion());
            if (byTypeAndVersion.putIfAbsent(key, upcaster) != null) {
                throw new IllegalStateException("Two upcasters for " + key);
            }
        }
    }

    public static AircraftEventUpcasters none() {
        return new AircraftEventUpcasters(List.of());
    }

    /** Runs every upcaster that applies, one version at a time. */
    public JsonNode upcast(String eventType, int schemaVersion, JsonNode payload) {
        JsonNode current = payload;
        int version = schemaVersion;
        EventUpcaster next;
        while ((next = byTypeAndVersion.get(key(eventType, version))) != null) {
            current = next.upcast(current);
            version++;
        }
        return current;
    }

    private static String key(String eventType, int version) {
        return eventType + "@v" + version;
    }
}
