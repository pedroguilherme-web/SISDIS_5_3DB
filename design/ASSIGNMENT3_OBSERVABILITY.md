# Assignment 3 - WP2 Observability (Aircraft & Maintenance)

## Logs
* One JSON object per line (`logback-spring.xml`, logstash encoder) with `service`, `instance`, `traceId`, `spanId`,
  `sagaId` and `trace_id` (OpenTelemetry agent). Profile `plain-logs` gives readable lines in the IDE.
* The T3 listener puts the `traceId` (from `traceparent` / `x-trace-id`) and the `sagaId` in the MDC, so every log line
  of a saga step has both.
* Kubernetes: Fluent Bit (DaemonSet) -> Loki -> Grafana (`k8s/infra/observability/loki.yaml`).
  Example query: `{app="aircraft-maintenance"} | json | sagaId="saga-1"`.

## Metrics (`/actuator/prometheus`, port 9090 in Kubernetes)

| Metric | Meaning |
|---|---|
| `http_server_requests_seconds_count` / `_bucket` | request rate, error rate (status 5xx) and latency histogram (p50/p95/p99) per endpoint |
| `aisafe_saga_step_total{step="T3",outcome,reason}` | T3 outcomes: COMPLETED, REJECTED (with reason code), COMPENSATED |
| `aisafe_saga_step_duration_seconds{kind=command|compensation}` | time to handle a T3 message (p50/p95/p99) |
| `aisafe_queue_depth{queue}` | messages waiting in the T3 queues and the dead letter queues (read every 15 s) |
| `resilience4j_circuitbreaker_state{name,state}` and `resilience4j_retry_calls_total` | state of the circuit breakers and retries of the outbound calls |
| `aisafe_outbound_fallback_total{dependency,cause}` | answers given by a fallback |

The SFO Saga counters belong to the orchestrator (Flight Operations, `/actuator/prometheus` on 8071):
`aisafe_saga_started_total`, `aisafe_saga_completed_total`, `aisafe_saga_compensated_total{step}` and
`aisafe_saga_duration_seconds{outcome}` (p50/p95/p99). This service exposes the counters of its own step.
Prometheus scrapes the pods of the three services (annotations `prometheus.io/*` in each Deployment).

Dashboard: `k8s/infra/observability/grafana-dashboard-aircraft.json` (request rate, 5xx %, p50/p95/p99,
T3 outcomes, T3 duration, queue depth, circuit breakers, ready pods).

## Traces
* Locally: Micrometer Tracing with the OpenTelemetry bridge creates the trace ids (in the logs); RabbitTemplate and the
  listeners have observation enabled, so `traceparent` goes in the AMQP headers.
* Kubernetes: the OpenTelemetry Java agent (in the image of each of the three services, enabled by `JAVA_TOOL_OPTIONS`) instruments HTTP, AMQP and
  JDBC and exports to the OTel collector -> Jaeger (`otel-collector.yaml`, `jaeger.yaml`). Micrometer tracing is off in
  the `k8s` profile, so spans are not created twice (ADR-008).
* The T3 reply keeps the trace id of the command (`traceparent`, `x-trace-id`), so the orchestrator's SFO trace includes
  T3 and its compensation.

## Health checks
* Liveness `/actuator/health/liveness`: only the JVM state (a broker outage must not restart the pod).
* Readiness `/actuator/health/readiness`: `readinessState`, `db` and `rabbit` - a pod without database or broker gets no traffic.

## Alerts (`prometheus.yaml`, rule group `aisafe-assignment3`)

| Alert | Expression (summary) | For |
|---|---|---|
| SagaCompensationRateHigh | compensated / (completed + rejected) > 5 % over 5 min | 1 min |
| CircuitBreakerOpen | `resilience4j_circuitbreaker_state{state="open"} == 1` | 1 min |
| HighP95Latency | p95 of `http_server_requests_seconds` > 500 ms | 2 min |
| DeadLetterQueueNotEmpty | `aisafe_queue_depth{queue=~".*dlq"} > 0` | 5 min |
