package aisafe.aircrafts.infrastructure.grpc;

import aisafe.grpc.aircraft.v1.AircraftCatalogGrpc;
import aisafe.security.application.JwtService;
import aisafe.security.infrastructure.OAuth2ResourceServerSupport;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyServerBuilder;
import io.netty.handler.ssl.ClientAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * Starts the gRPC server of the Aircraft Catalog (port {@code aisafe.grpc.port}, default 9091).
 *
 * <p>Zero trust: every call needs {@code authorization: Bearer <token>} in the metadata - a Keycloak token
 * (client credentials of the calling service) or a service token signed with the shared secret (Flight Operations).
 * With the {@code tls} profile the server uses the same certificates as HTTPS and requires a client
 * certificate of the group CA (mTLS).
 */
@Component
public class GrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerLifecycle.class);
    static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final AircraftCatalogGrpcService service;
    private final JwtService jwtService;
    private final ObjectProvider<OAuth2ResourceServerSupport> oauth2;
    private final ObjectProvider<SslBundles> sslBundles;
    private final boolean enabled;
    private final int port;
    private final String tlsBundle;
    private Server server;

    public GrpcServerLifecycle(AircraftCatalogGrpcService service, JwtService jwtService,
                               ObjectProvider<OAuth2ResourceServerSupport> oauth2, ObjectProvider<SslBundles> sslBundles,
                               @Value("${aisafe.grpc.enabled:true}") boolean enabled,
                               @Value("${aisafe.grpc.port:9091}") int port,
                               @Value("${aisafe.tls.client-bundle:}") String tlsBundle) {
        this.service = service;
        this.jwtService = jwtService;
        this.oauth2 = oauth2;
        this.sslBundles = sslBundles;
        this.enabled = enabled;
        this.port = port;
        this.tlsBundle = tlsBundle;
    }

    @Override
    public void start() {
        if (!enabled) {
            return;
        }
        try {
            NettyServerBuilder builder = NettyServerBuilder.forAddress(new InetSocketAddress(port))
                    .addService(ServerInterceptors.intercept(AircraftCatalogGrpc.bindService(service), authentication()));
            SslBundles bundles = sslBundles.getIfAvailable();
            if (tlsBundle != null && !tlsBundle.isBlank() && bundles != null) {
                SslBundle bundle = bundles.getBundle(tlsBundle);
                builder.sslContext(GrpcSslContexts.configure(
                                io.netty.handler.ssl.SslContextBuilder.forServer(bundle.getManagers().getKeyManagerFactory()))
                        .trustManager(bundle.getManagers().getTrustManagerFactory())
                        .clientAuth(ClientAuth.REQUIRE)
                        .build());
            }
            server = builder.build().start();
            log.info("gRPC AircraftCatalog listening on port {}{}", server.getPort(),
                    tlsBundle == null || tlsBundle.isBlank() ? "" : " (mTLS)");
        } catch (IOException e) {
            throw new IllegalStateException("Could not start the gRPC server on port " + port, e);
        }
    }

    /** Rejects calls without a valid token with UNAUTHENTICATED. */
    ServerInterceptor authentication() {
        return new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                               ServerCallHandler<Q, R> next) {
                String value = headers.get(AUTHORIZATION);
                if (value == null || !value.startsWith("Bearer ") || !valid(value.substring(7))) {
                    call.close(Status.UNAUTHENTICATED.withDescription("A valid bearer token is required"), new Metadata());
                    return new ServerCall.Listener<>() {
                    };
                }
                return next.startCall(call, headers);
            }
        };
    }

    private boolean valid(String token) {
        OAuth2ResourceServerSupport support = oauth2.getIfAvailable();
        if (support != null) {
            try {
                support.jwtDecoder().decode(token);
                return true;
            } catch (RuntimeException e) {
                // not a Keycloak token: Flight Operations calls with a service token signed with the shared secret
            }
        }
        try {
            return jwtService.isTokenValid(token);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public void stop() {
        if (server != null) {
            server.shutdown();
            try {
                server.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            server = null;
        }
    }

    @Override
    public boolean isRunning() {
        return server != null && !server.isShutdown();
    }

    /** Port the server listens on (useful with port 0 in tests). */
    public int port() {
        return server == null ? -1 : server.getPort();
    }
}
