package aisafe.shared.infrastructure.resilience;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Resilience values of the outbound calls (see the resilience table in design/ASSIGNMENT3_RESILIENCE.md).
 * Defaults follow the Group 5 values of Table 1: timeout 850 ms, circuit breaker 40 % over 15 calls.
 * Retry uses 3 attempts here (not 4) because these calls are made while a user waits for the answer.
 */
@ConfigurationProperties(prefix = "aisafe.resilience")
public record ResilienceProperties(
        Duration timeout,
        Duration connectTimeout,
        int retryMaxAttempts,
        Duration retryInitialInterval,
        float circuitBreakerFailureRate,
        int circuitBreakerWindow,
        Duration circuitBreakerOpenWait,
        int bulkheadMaxConcurrentCalls) {

    public ResilienceProperties {
        timeout = timeout != null ? timeout : Duration.ofMillis(850);
        connectTimeout = connectTimeout != null ? connectTimeout : Duration.ofMillis(500);
        retryMaxAttempts = retryMaxAttempts > 0 ? retryMaxAttempts : 3;
        retryInitialInterval = retryInitialInterval != null ? retryInitialInterval : Duration.ofMillis(200);
        circuitBreakerFailureRate = circuitBreakerFailureRate > 0 ? circuitBreakerFailureRate : 40f;
        circuitBreakerWindow = circuitBreakerWindow > 0 ? circuitBreakerWindow : 15;
        circuitBreakerOpenWait = circuitBreakerOpenWait != null ? circuitBreakerOpenWait : Duration.ofSeconds(30);
        bulkheadMaxConcurrentCalls = bulkheadMaxConcurrentCalls > 0 ? bulkheadMaxConcurrentCalls : 20;
    }

    public static ResilienceProperties defaults() {
        return new ResilienceProperties(null, null, 0, null, 0f, 0, null, 0);
    }
}
