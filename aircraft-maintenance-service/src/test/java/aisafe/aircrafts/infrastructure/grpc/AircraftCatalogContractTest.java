package aisafe.aircrafts.infrastructure.grpc;

import aisafe.aircrafts.domain.Aircraft;
import aisafe.aircrafts.domain.AircraftModel;
import aisafe.aircrafts.domain.AircraftModelRepository;
import aisafe.aircrafts.domain.AircraftRepository;
import aisafe.aircrafts.domain.AircraftStatus;
import aisafe.aircrafts.domain.Manufacturer;
import aisafe.aircrafts.domain.RegistrationNumber;
import aisafe.grpc.aircraft.v1.AircraftCatalogGrpc;
import aisafe.grpc.aircraft.v1.AircraftCatalogProto;
import aisafe.grpc.aircraft.v1.AircraftModelReply;
import aisafe.grpc.aircraft.v1.AircraftReply;
import aisafe.grpc.aircraft.v1.GetAircraftModelRequest;
import aisafe.grpc.aircraft.v1.GetAircraftRequest;
import aisafe.security.application.JwtService;
import aisafe.security.domain.Role;
import aisafe.security.domain.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.Descriptors;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Contract test of the gRPC Aircraft Catalog (Protocol Buffers contract, A3 group of 4).
 * <ol>
 *   <li>Schema: every message, field number and type the consumers rely on (contracts/aircraft-catalog-grpc-v1.json)
 *   is still in aircraft_catalog.proto. Changing a number or a type, or removing a field, breaks this test.</li>
 *   <li>Provider verification: the real gRPC server (Netty, HTTP/2) answers the interactions of the contract.</li>
 * </ol>
 */
@DisplayName("gRPC AircraftCatalog contract")
class AircraftCatalogContractTest {

    private static final String SECRET = "dGVzdC1vbmx5LWp3dC1zZWNyZXQta2V5LWZvci11bml0LXRlc3Rz";
    private static JsonNode contract;
    private static GrpcServerLifecycle server;
    private static ManagedChannel channel;
    private static String token;

    @BeforeAll
    static void start() throws Exception {
        try (InputStream in = AircraftCatalogContractTest.class.getResourceAsStream("/contracts/aircraft-catalog-grpc-v1.json")) {
            contract = new ObjectMapper().readTree(in);
        }
        AircraftModel a320 = new AircraftModel("Airbus A320neo", Manufacturer.AIRBUS, 24210.0, 6570.0, 828.0, null, 240, 1950);
        AircraftModelRepository models = mock(AircraftModelRepository.class);
        when(models.findByModelName(any())).thenReturn(Optional.empty());
        when(models.findByModelName("Airbus A320neo")).thenReturn(Optional.of(a320));
        AircraftRepository aircraft = mock(AircraftRepository.class);
        when(aircraft.findByRegistrationNumber(any())).thenReturn(Optional.empty());
        when(aircraft.findByRegistrationNumber(new RegistrationNumber("CS-TKA"))).thenReturn(Optional.of(new Aircraft(
                AircraftStatus.AVAILABLE, LocalDate.of(2019, 5, 25), a320, new RegistrationNumber("CS-TKA"), 180, 6570.0, List.of())));

        JwtService jwt = new JwtService(SECRET, 60000);
        StaticListableBeanFactory none = new StaticListableBeanFactory();
        server = new GrpcServerLifecycle(new AircraftCatalogGrpcService(models, aircraft), jwt,
                none.getBeanProvider(aisafe.security.infrastructure.OAuth2ResourceServerSupport.class),
                none.getBeanProvider(org.springframework.boot.ssl.SslBundles.class), true, 0, "");
        server.start();
        channel = NettyChannelBuilder.forAddress("127.0.0.1", server.port()).usePlaintext().build();
        token = jwt.generateToken(new User("flight-operations", "x", Role.FLIGHT_PLANNER));
    }

    @AfterAll
    static void stop() {
        channel.shutdownNow();
        server.stop();
    }

    private AircraftCatalogGrpc.BlockingStub stub() {
        Metadata headers = new Metadata();
        headers.put(GrpcServerLifecycle.AUTHORIZATION, "Bearer " + token);
        return AircraftCatalogGrpc.newBlockingStub(io.grpc.ClientInterceptors.intercept(channel,
                MetadataUtils.newAttachHeadersInterceptor(headers))).withDeadlineAfter(2, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("The .proto keeps every field number and type of the contract")
    void schemaIsCompatible() {
        Descriptors.FileDescriptor file = AircraftCatalogProto.getDescriptor();
        contract.get("messages").fields().forEachRemaining(message -> {
            Descriptors.Descriptor type = file.findMessageTypeByName(message.getKey());
            assertNotNull(type, "message " + message.getKey() + " was removed");
            message.getValue().fields().forEachRemaining(field -> {
                Descriptors.FieldDescriptor f = type.findFieldByName(field.getKey());
                assertNotNull(f, message.getKey() + "." + field.getKey() + " was removed");
                assertEquals(field.getValue().get(0).asInt(), f.getNumber(), "number of " + field.getKey());
                assertEquals(field.getValue().get(1).asText(), f.getType().name(), "type of " + field.getKey());
            });
        });
        Descriptors.ServiceDescriptor service = file.findServiceByName("AircraftCatalog");
        assertEquals(contract.get("service").asText(), service.getFullName());
        contract.get("methods").fields().forEachRemaining(m -> {
            Descriptors.MethodDescriptor method = service.findMethodByName(m.getKey());
            assertNotNull(method, "method " + m.getKey() + " was removed");
            assertEquals(m.getValue().get(0).asText(), method.getInputType().getName());
            assertEquals(m.getValue().get(1).asText(), method.getOutputType().getName());
        });
    }

    @Test
    @DisplayName("The provider answers every interaction of the contract")
    void providerHonoursInteractions() {
        for (JsonNode interaction : contract.get("interactions")) {
            String method = interaction.get("method").asText();
            try {
                Map<String, Object> answer = call(method, interaction.get("request"));
                assertFalse(interaction.has("status"), interaction.get("description") + ": expected an error");
                interaction.get("response").fields().forEachRemaining(expected ->
                        assertEquals(expected.getValue().asText(), String.valueOf(answer.get(expected.getKey())),
                                interaction.get("description") + ": " + expected.getKey()));
            } catch (StatusRuntimeException e) {
                assertTrue(interaction.has("status"), interaction.get("description") + ": unexpected " + e.getStatus());
                assertEquals(interaction.get("status").asText(), e.getStatus().getCode().name());
            }
        }
    }

    @Test
    @DisplayName("A call without a token is refused (zero trust)")
    void needsToken() {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, () ->
                AircraftCatalogGrpc.newBlockingStub(channel).getAircraftModel(
                        GetAircraftModelRequest.newBuilder().setModelName("Airbus A320neo").build()));
        assertEquals(Status.Code.UNAUTHENTICATED, e.getStatus().getCode());
    }

    private Map<String, Object> call(String method, JsonNode request) {
        if ("GetAircraftModel".equals(method)) {
            AircraftModelReply r = stub().getAircraftModel(GetAircraftModelRequest.newBuilder()
                    .setModelName(request.get("model_name").asText()).build());
            return Map.of("model_name", r.getModelName(), "minimum_runway_length_meters", r.getMinimumRunwayLengthMeters());
        }
        AircraftReply r = stub().getAircraft(GetAircraftRequest.newBuilder()
                .setRegistrationNumber(request.get("registration_number").asText()).build());
        return Map.of("registration_number", r.getRegistrationNumber(), "status", r.getStatus(),
                "model.minimum_runway_length_meters", r.getModel().getMinimumRunwayLengthMeters());
    }
}
