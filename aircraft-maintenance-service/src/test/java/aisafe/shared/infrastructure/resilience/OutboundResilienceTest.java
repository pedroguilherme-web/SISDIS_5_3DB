package aisafe.shared.infrastructure.resilience;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.http.HttpStatus;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OutboundResilienceTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private OutboundResilience resilience(int attempts) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("meters", meters);
        ResilienceProperties p = new ResilienceProperties(Duration.ofMillis(300), Duration.ofMillis(200), attempts,
                Duration.ofMillis(10), 40f, 15, Duration.ofSeconds(30), 2);
        return new OutboundResilience(p, beans.getBeanProvider(MeterRegistry.class));
    }

    @Test
    void retriesTransientFailuresAndThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        String result = resilience(3).call("dep", () -> {
            if (calls.incrementAndGet() < 3) {
                throw new ResourceAccessException("timeout");
            }
            return "ok";
        }, () -> "fallback");

        assertEquals("ok", result);
        assertEquals(3, calls.get());
    }

    @Test
    void doesNotRetryClientErrorsAndUsesTheFallback() {
        AtomicInteger calls = new AtomicInteger();
        String result = resilience(3).call("dep", () -> {
            calls.incrementAndGet();
            throw new HttpClientErrorException(HttpStatus.NOT_FOUND);
        }, () -> "fallback");

        assertEquals("fallback", result);
        assertEquals(1, calls.get());
    }

    @Test
    void opensTheCircuitAt40PercentOf15Calls() {
        OutboundResilience r = resilience(1);
        AtomicInteger calls = new AtomicInteger();
        for (int i = 0; i < 15; i++) {
            boolean fail = i < 6; // 6 of 15 = 40 %
            r.call("dep", () -> {
                calls.incrementAndGet();
                if (fail) {
                    throw new ResourceAccessException("down");
                }
                return "ok";
            }, () -> "fallback");
        }
        assertEquals(CircuitBreaker.State.OPEN, r.state("dep"));

        String result = r.call("dep", () -> {
            calls.incrementAndGet();
            return "ok";
        }, () -> "fallback");
        assertEquals("fallback", result);
        assertEquals(15, calls.get(), "an open circuit does not call the service");
        assertEquals(1.0, meters.get("aisafe.outbound.fallback").tag("cause", "CallNotPermittedException").counter().count());
    }

    @Test
    void slowAnswerHitsTheTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("42".getBytes());
            exchange.close();
        });
        server.start();
        try {
            ResilienceProperties p = new ResilienceProperties(Duration.ofMillis(200), Duration.ofMillis(200), 1,
                    Duration.ofMillis(10), 40f, 15, Duration.ofSeconds(30), 2);
            RestClient client = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .requestFactory(new ResilienceConfiguration().outboundRequestFactory(p))
                    .build();
            long start = System.nanoTime();
            String result = resilience(1).call("slow", () -> client.get().uri("/slow").retrieve().body(String.class),
                    () -> "fallback");
            long ms = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals("fallback", result);
            assertTrue(ms < 900, "gave up after the timeout, took " + ms + " ms");
        } finally {
            server.stop(0);
        }
    }
}
