package aisafe.saga.infrastructure.grpc;

import aisafe.grpc.aircraft.v1.AircraftCatalogGrpc;
import aisafe.grpc.aircraft.v1.AircraftReply;
import aisafe.grpc.aircraft.v1.GetAircraftRequest;
import aisafe.saga.application.AircraftCatalog;
import aisafe.security.application.JwtService;
import aisafe.security.domain.Role;
import aisafe.security.domain.User;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.MetadataUtils;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * gRPC client of the Aircraft Catalog of Aircraft &amp; Maintenance (internal synchronous interaction, group of 4).
 * Gives the model and the minimum runway length that the T2 command needs (rule R2). Deadline 850 ms.
 * The call carries a short service token (zero trust); the services share the JWT secret of the legacy mode.
 */
@Component
public class GrpcAircraftCatalog implements AircraftCatalog {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel channel;
    private final JwtService jwtService;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GrpcAircraftCatalog.class);
    private final long deadlineMs;

    public GrpcAircraftCatalog(@Value("${services.aircraft.grpc-host:localhost}") String host,
                               @Value("${services.aircraft.grpc-port:9091}") int port,
                               @Value("${services.aircraft.grpc-deadline-ms:850}") long deadlineMs,
                               JwtService jwtService) {
        this.channel = NettyChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.jwtService = jwtService;
        this.deadlineMs = deadlineMs;
    }

    @Override
    public Optional<AircraftInfo> find(String registration) {
        try {
            return call(registration);
        } catch (CatalogUnavailableException first) {
            // one retry: the first call of a new channel can miss the deadline while the connection is set up
            log.warn("gRPC catalog call failed ({}), trying once more", first.getMessage());
            return call(registration);
        }
    }

    private Optional<AircraftInfo> call(String registration) {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, "Bearer " + jwtService.generateToken(
                new User("flight-operations-service", "n/a", Role.ADMIN)));
        try {
            AircraftReply reply = AircraftCatalogGrpc.newBlockingStub(io.grpc.ClientInterceptors.intercept(channel,
                            MetadataUtils.newAttachHeadersInterceptor(headers)))
                    .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                    .getAircraft(GetAircraftRequest.newBuilder().setRegistrationNumber(registration.toUpperCase()).build());
            return Optional.of(new AircraftInfo(reply.getRegistrationNumber(), reply.getStatus(),
                    reply.getModel().getModelName(), reply.getModel().getMinimumRunwayLengthMeters()));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw new CatalogUnavailableException("Aircraft catalog unavailable: " + e.getStatus(), e);
        }
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }
}
