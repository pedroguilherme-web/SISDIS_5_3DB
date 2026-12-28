# Assignment 3 - WP3 Resilience (Aircraft & Maintenance)

## Interactions, failure modes and patterns

| Interaction | Type | Failure modes | Patterns | Values | Why |
|---|---|---|---|---|---|
| Aircraft -> Flight Operations (flight hours, timeline, "has flights") | sync HTTP GET, on behalf of the service (client credentials) | slow answer, service down, 5xx | Timeout, Retry (exp. backoff + jitter), Circuit Breaker, Bulkhead, Fallback | timeout 850 ms, 3 attempts (200 ms x2, +-50 %), CB 40 % of 15 calls, open 30 s, bulkhead 20 | read-only and idempotent, so retry is safe; the values of Table 1 are reused for consistency, but 3 attempts (not 4) because a user waits. Fallback: 0 hours / empty list. "Has flights" before a delete has **no** safe fallback: 503 (fail closed), except in the local demo profiles |
| Aircraft -> Airports & Routes (compatible routes) | sync HTTP GET, user token propagated | idem | idem | idem | fallback: empty list, the rest of the answer still works |
| Orchestrator -> Aircraft (T3 command/compensation) | async AMQP, competing consumers on 3 replicas | duplicate, out of order, poison message, replica dies mid-step, two sagas at once | idempotent inbox, optimistic concurrency (expected version), retry of the listener, DLQ | listener 3 attempts, then `aisafe.saga.t3.aircraft-maintenance.dlq` | at-least-once delivery; the message stays in the queue if the replica dies (no ack) |
| Outbox -> RabbitMQ | async | broker down, replica stops with rows not sent | transactional outbox, relay every 2 s, orphan take-over after 30 s | `aisafe.outbox.orphan-after=PT30S` | no event is lost; a duplicate is ignored by the idempotent projections |
| Projections <- RabbitMQ | async | failure while applying | retry 3, DLQ `aisafe.aircraft.projections.dlq` | | the event store projection can rebuild the read model anyway |
| gRPC Aircraft Catalog (consumers) | sync HTTP/2 | slow, down | deadline on the client (stub `withDeadlineAfter`) | 850 ms recommended | consumers must not wait without limit |
| Flight Operations -> Airports & Routes (mandatory values) | sync HTTP | | Retry 4, CB 40 %/15, timeout 850 ms | Table 1 | responsibility of Flight Operations |

Dead letter queues: `GET /api/admin/dlq` lists both DLQs with their counts; `POST /api/admin/dlq/{queue}/reprocess?limit=N`
republishes the messages to the exchange and routing key they first had (from the `x-death` header). ADMIN only.

## Failure experiments (aircraft side)

### Experiment 1 - a participant instance stops in the middle of an SFO Saga (same for all groups)
* **Hypothesis**: if the replica that is handling a T3 command dies, the command is not lost and the saga still ends with
  exactly one answer; no aircraft is reserved twice.
* **Steady state**: 3 replicas ready, T3 p95 < 200 ms, DLQ empty, `aisafe_saga_step_total` growing.
* **Fault**: `kubectl -n aisafe delete pod <aircraft pod> --grace-period=0 --force` while sagas are running
  (or kill one instance locally while the A3 Postman collection runs).
* **Expected behaviour**: the unacknowledged message is redelivered to another replica; the inbox returns the stored reply if
  the first replica had already committed, otherwise the step runs again with the expected-version check. Readiness removes the pod;
  the Deployment creates a new one; outbox rows of the dead pod are published by another pod after 30 s.
* **Evidence to collect**: trace id of the saga in Jaeger, log lines with the same `sagaId` on two pods (Loki), timestamp of the
  pod deletion, Grafana panels "T3 outcomes" and "Pods".

### Experiment 2 - variant F0 (2 s latency Flight Operations -> Airports & Routes)
Run by Airports & Routes (`AISAFE_FAULT_LATENCY_MS=2000`, see `airports-routes-service/docs/assignment3-f0-gaum.md`).
Effect on this service: none directly; the orchestrator's timeout (850 ms) and circuit breaker reject new sagas, so fewer T3
commands arrive (visible in "T3 outcomes").

Results of the experiments (timestamps, trace ids, screenshots) must be taken in the group's own cluster and go in the report.
