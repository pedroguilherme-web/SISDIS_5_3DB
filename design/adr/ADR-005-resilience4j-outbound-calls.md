# ADR-005: Resilience4j on the outbound synchronous calls

- **Status:** Accepted
- **Date:** 2026-12-28
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context
Aircraft & Maintenance calls Flight Operations (flight hours, "has flights") and Airports & Routes (compatible routes) while a
user waits. These services can be slow or down (experiment F0 adds 2 s of latency in the group).

## Decision
* `OutboundResilience`: `Retry(CircuitBreaker(Bulkhead(call)))` per dependency, with the read timeout of the HTTP client as the
  Timeout pattern. Values: timeout 850 ms, retry 3 attempts with exponential backoff 200 ms x2 and +-50 % jitter (only on IO
  errors and 5xx), circuit breaker 40 % of the last 15 calls (count based), open 30 s, 3 calls half-open, bulkhead 20 concurrent
  calls without waiting. All are properties (`aisafe.resilience.*`).
* Fallbacks: default values for read data; for the "has flights" check before deleting an aircraft there is no safe default,
  so the command is refused with 503 + `Retry-After` (fail closed). The local demo profiles allow it, to keep the A2 demo
  runnable without Flight Operations.
* Metrics of Resilience4j go to Prometheus (alert "circuit breaker open for more than 1 minute").

## Alternatives considered
1. **Spring Framework 7 `@Retryable` / `@ConcurrencyLimit`**: no circuit breaker.
2. **Retry 4 times (Table 1 value)**: Table 1 is mandatory only for Flight Operations -> Airports & Routes; 4 x 850 ms plus
   backoff would exceed the latency budget of a user request.
3. **TimeLimiter of Resilience4j**: needs an async call; the client read timeout gives the same effect with blocking calls.

## Consequences
* A dependency outage costs at most ~3 s before the circuit opens and then answers immediately with the fallback.
* Data shown from a fallback may be incomplete (0 hours); this is logged and counted (`aisafe_outbound_fallback_total`).
