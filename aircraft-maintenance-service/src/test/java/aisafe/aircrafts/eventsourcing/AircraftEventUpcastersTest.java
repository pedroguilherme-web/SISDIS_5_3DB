package aisafe.aircrafts.eventsourcing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("AircraftEventUpcasters Tests")
class AircraftEventUpcastersTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** Example of a schema change: an old payload called the field "maxRangeKm" instead of "range". */
    private static final EventUpcaster RENAME_RANGE_V0_TO_V1 = new EventUpcaster() {
        public String eventType() { return AircraftEventTypes.AIRCRAFT_UPDATED; }
        public int fromVersion() { return 0; }
        public JsonNode upcast(JsonNode payload) {
            ObjectNode copy = payload.deepCopy();
            copy.set("range", copy.remove("maxRangeKm"));
            return copy;
        }
    };

    /** Second step of the chain: an even older version had no "features". */
    private static final EventUpcaster ADD_FEATURES_MINUS1_TO_V0 = new EventUpcaster() {
        public String eventType() { return AircraftEventTypes.AIRCRAFT_UPDATED; }
        public int fromVersion() { return -1; }
        public JsonNode upcast(JsonNode payload) {
            ObjectNode copy = payload.deepCopy();
            copy.putArray("features");
            return copy;
        }
    };

    @Test
    @DisplayName("Leaves a payload already in the current version untouched")
    void currentVersionIsUntouched() throws Exception {
        AircraftEventUpcasters upcasters = new AircraftEventUpcasters(List.of(RENAME_RANGE_V0_TO_V1));
        JsonNode payload = mapper.readTree("{\"range\":5000.0}");

        assertEquals(payload, upcasters.upcast(AircraftEventTypes.AIRCRAFT_UPDATED, 1, payload));
    }

    @Test
    @DisplayName("Chains the upcasters until the current version")
    void chainsUpcasters() throws Exception {
        AircraftEventUpcasters upcasters = new AircraftEventUpcasters(List.of(RENAME_RANGE_V0_TO_V1, ADD_FEATURES_MINUS1_TO_V0));
        JsonNode old = mapper.readTree("{\"maxRangeKm\":5000.0}");

        JsonNode upgraded = upcasters.upcast(AircraftEventTypes.AIRCRAFT_UPDATED, -1, old);

        assertEquals(5000.0, upgraded.get("range").asDouble());
        assertFalse(upgraded.has("maxRangeKm"));
        assertTrue(upgraded.get("features").isArray());
    }

    @Test
    @DisplayName("Only applies to its own event type")
    void ignoresOtherEventTypes() throws Exception {
        AircraftEventUpcasters upcasters = new AircraftEventUpcasters(List.of(RENAME_RANGE_V0_TO_V1));
        JsonNode payload = mapper.readTree("{\"maxRangeKm\":5000.0}");

        assertEquals(payload, upcasters.upcast(AircraftEventTypes.AIRCRAFT_REGISTERED, 0, payload));
    }

    @Test
    @DisplayName("Refuses two upcasters for the same type and version")
    void refusesDuplicates() {
        assertThrows(IllegalStateException.class,
                () -> new AircraftEventUpcasters(List.of(RENAME_RANGE_V0_TO_V1, RENAME_RANGE_V0_TO_V1)));
    }
}
