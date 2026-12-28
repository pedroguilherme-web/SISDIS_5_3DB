package aisafe.shared.infrastructure.resilience;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * A3 WP3: Resilience4j around the synchronous calls this service makes to other services
 * (Flight Operations and Airports &amp; Routes). All of them are read-only (GET), so they can be retried.
 *
 * <p>Order of the decorators: {@code Retry( CircuitBreaker( Bulkhead( call ) ) )}. The timeout is the
 * read timeout of the HTTP client ({@link ResilienceProperties#timeout()}): a call that takes longer fails
 * with {@link ResourceAccessException} and counts as a failure. When everything fails, or the circuit is
 * open, or the bulkhead is full, the fallback value of the caller is returned (graceful degradation).
 */
@Component
public class OutboundResilience {

    private static final Logger log = LoggerFactory.getLogger(OutboundResilience.class);

    private final CircuitBreakerRegistry circuitBreakers;
    private final RetryRegistry retries;
    private final BulkheadRegistry bulkheads;
    private final MeterRegistry meterRegistry;

    public OutboundResilience(ResilienceProperties properties, ObjectProvider<MeterRegistry> meterRegistry) {
        CircuitBreakerConfig cb = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(properties.circuitBreakerWindow())
                .minimumNumberOfCalls(properties.circuitBreakerWindow())
                .failureRateThreshold(properties.circuitBreakerFailureRate())
                .waitDurationInOpenState(properties.circuitBreakerOpenWait())
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .build();
        RetryConfig retry = RetryConfig.custom()
                .maxAttempts(properties.retryMaxAttempts())
                // exponential backoff with jitter: 200 ms, 400 ms, ... each +-50 %
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(
                        properties.retryInitialInterval(), 2.0, 0.5))
                .retryExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .ignoreExceptions(CallNotPermittedException.class, BulkheadFullException.class)
                .build();
        BulkheadConfig bulkhead = BulkheadConfig.custom()
                .maxConcurrentCalls(properties.bulkheadMaxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)
                .build();
        this.circuitBreakers = CircuitBreakerRegistry.of(cb);
        this.retries = RetryRegistry.of(retry);
        this.bulkheads = BulkheadRegistry.of(bulkhead);
        this.meterRegistry = meterRegistry.getIfAvailable();
        if (this.meterRegistry != null) {
            TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(circuitBreakers).bindTo(this.meterRegistry);
            TaggedRetryMetrics.ofRetryRegistry(retries).bindTo(this.meterRegistry);
            TaggedBulkheadMetrics.ofBulkheadRegistry(bulkheads).bindTo(this.meterRegistry);
        }
    }

    /**
     * Calls a dependency with retry, circuit breaker and bulkhead. On failure returns the fallback.
     *
     * @param dependency name of the called service (one circuit breaker per dependency)
     */
    public <T> T call(String dependency, Supplier<T> call, Supplier<T> fallback) {
        CircuitBreaker circuitBreaker = circuitBreakers.circuitBreaker(dependency);
        Retry retry = retries.retry(dependency);
        Bulkhead bulkhead = bulkheads.bulkhead(dependency);
        Supplier<T> decorated = Retry.decorateSupplier(retry,
                CircuitBreaker.decorateSupplier(circuitBreaker,
                        Bulkhead.decorateSupplier(bulkhead, call)));
        try {
            return decorated.get();
        } catch (RuntimeException e) {
            log.warn("Call to {} failed ({}), circuit {}: using fallback", dependency,
                    e.getClass().getSimpleName() + ": " + e.getMessage(), circuitBreaker.getState());
            if (meterRegistry != null) {
                Counter.builder("aisafe.outbound.fallback").tag("dependency", dependency)
                        .tag("cause", e.getClass().getSimpleName()).register(meterRegistry).increment();
            }
            return fallback.get();
        }
    }

    public CircuitBreaker.State state(String dependency) {
        return circuitBreakers.circuitBreaker(dependency).getState();
    }
}
