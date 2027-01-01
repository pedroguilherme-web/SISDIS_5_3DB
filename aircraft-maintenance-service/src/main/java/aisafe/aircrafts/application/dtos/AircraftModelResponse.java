package aisafe.aircrafts.application.dtos;

import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.Manufacturer;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Response DTO representing an aircraft model.")
public record AircraftModelResponse(
        String modelName,
        Manufacturer manufacturer,
        Double fuelCapacity,
        Double maxRange,
        Double cruisingSpeed,
        boolean hasImage,
        Integer maximumSeatingCapacity,
        @Schema(description = "Minimum runway length required by the model, in metres (rule R2).")
        Integer minimumRunwayLengthMeters
) {
    /** Response without the runway length (models registered before rule R2). */
    public AircraftModelResponse(String modelName, Manufacturer manufacturer, Double fuelCapacity, Double maxRange,
                                 Double cruisingSpeed, boolean hasImage, Integer maximumSeatingCapacity) {
        this(modelName, manufacturer, fuelCapacity, maxRange, cruisingSpeed, hasImage, maximumSeatingCapacity, null);
    }

    public static AircraftModelResponse from(AircraftModel model) {
        return new AircraftModelResponse(
                model.getModelName(),
                model.getManufacturer(),
                model.getFuelCapacity(),
                model.getMaxRange(),
                model.getCruisingSpeed(),
                model.getImage() != null,
                model.getMaximumSeatingCapacity(),
                model.getMinimumRunwayLengthMeters()
        );
    }
}