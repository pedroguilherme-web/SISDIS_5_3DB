package aisafe.aircrafts.domain;

import aisafe.aircrafts.application.dtos.AircraftModelResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AircraftModelRunwayTest {

    @Test
    void keepsTheMinimumRunwayLengthOfTheModel() {
        AircraftModel model = new AircraftModel("Airbus A320neo", Manufacturer.AIRBUS, 24210.0, 6570.0, 828.0, null, 240, 1950);

        assertEquals(1950, model.getMinimumRunwayLengthMeters());
        assertEquals(1950, AircraftModelResponse.from(model).minimumRunwayLengthMeters());
    }

    @Test
    void modelsWithoutRunwayLengthStillWork() {
        AircraftModel model = new AircraftModel("Old model", Manufacturer.BOEING, 1000.0, 1000.0, 500.0, null, 100);

        assertNull(model.getMinimumRunwayLengthMeters());
    }

    @Test
    void rejectsNonPositiveRunwayLength() {
        assertThrows(AircraftInvalidFieldException.class,
                () -> new AircraftModel("Bad", Manufacturer.AIRBUS, 1000.0, 1000.0, 500.0, null, 100, 0));
    }
}
