package aisafe.aircrafts.infrastructure.grpc;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.AircraftModelRepository;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.grpc.aircraft.v1.AircraftCatalogGrpc;
import aisafe.grpc.aircraft.v1.AircraftModelReply;
import aisafe.grpc.aircraft.v1.AircraftReply;
import aisafe.grpc.aircraft.v1.GetAircraftModelRequest;
import aisafe.grpc.aircraft.v1.GetAircraftRequest;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * gRPC implementation of the Aircraft Catalog (aircraft_catalog.proto): same data as the HTTP lookups,
 * in Protocol Buffers over HTTP/2.
 */
@Component
public class AircraftCatalogGrpcService implements AircraftCatalogGrpc.AsyncService {

    private final AircraftModelRepository models;
    private final AircraftRepository aircraft;

    public AircraftCatalogGrpcService(AircraftModelRepository models, AircraftRepository aircraft) {
        this.models = models;
        this.aircraft = aircraft;
    }

    @Override
    @Transactional(readOnly = true)
    public void getAircraftModel(GetAircraftModelRequest request, StreamObserver<AircraftModelReply> response) {
        if (request.getModelName().isBlank()) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("model_name is required").asRuntimeException());
            return;
        }
        models.findByModelName(request.getModelName()).ifPresentOrElse(model -> {
            response.onNext(toReply(model));
            response.onCompleted();
        }, () -> response.onError(Status.NOT_FOUND
                .withDescription("Aircraft model '" + request.getModelName() + "' not found").asRuntimeException()));
    }

    @Override
    @Transactional(readOnly = true)
    public void getAircraft(GetAircraftRequest request, StreamObserver<AircraftReply> response) {
        RegistrationNumber registration;
        try {
            registration = new RegistrationNumber(request.getRegistrationNumber());
        } catch (RuntimeException e) {
            response.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
            return;
        }
        aircraft.findByRegistrationNumber(registration).ifPresentOrElse(a -> {
            response.onNext(toReply(a));
            response.onCompleted();
        }, () -> response.onError(Status.NOT_FOUND
                .withDescription("Aircraft '" + request.getRegistrationNumber() + "' not found").asRuntimeException()));
    }

    static AircraftModelReply toReply(AircraftModel model) {
        return AircraftModelReply.newBuilder()
                .setModelName(model.getModelName())
                .setManufacturer(model.getManufacturer().name())
                .setMaxRangeKm(model.getMaxRange())
                .setMaximumSeatingCapacity(model.getMaximumSeatingCapacity())
                .setMinimumRunwayLengthMeters(model.getMinimumRunwayLengthMeters() == null ? 0 : model.getMinimumRunwayLengthMeters())
                .build();
    }

    static AircraftReply toReply(Aircraft a) {
        AircraftReply.Builder reply = AircraftReply.newBuilder()
                .setRegistrationNumber(a.getRegistrationNumber().getNumber())
                .setStatus(a.getStatus().name())
                .setSeatCapacity(a.getSeatCapacity());
        if (a.getModel() != null) {
            reply.setModel(toReply(a.getModel()));
        }
        return reply.build();
    }
}
