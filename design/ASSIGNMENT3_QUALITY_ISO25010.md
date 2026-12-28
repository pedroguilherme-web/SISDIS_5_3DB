# Assignment 3 - Quality evaluation (ISO/IEC 25010), Aircraft & Maintenance view

Variant **Q1**: Performance efficiency (time behaviour) and Maintainability (modifiability) are mandatory; the group adds
Reliability (fault tolerance) and Security (integrity).

| # | Characteristic | Scenario (source, stimulus, environment, artefact, response, measure) | Mechanisms | Evidence |
|---|---|---|---|---|
| QS1 | Performance efficiency - time behaviour | 60 concurrent users read the fleet view and the aircraft state during normal operation; the service answers with p95 < 300 ms | CQRS read model (one row per aircraft), snapshots every 10 events (a rebuild reads at most 9 events after the snapshot), HPA 2-6 pods | k6 summary, Grafana "Latency p50/p95/p99", HPA log (WP5) |
| QS2 | Performance efficiency - time behaviour | the orchestrator sends T3 commands; each is answered in < 200 ms (p95) | indexed reservation lookup, single transaction, competing consumers on 3 replicas | `aisafe_saga_step_duration_seconds` |
| QS3 | Maintainability - modifiability | a developer must change the payload of an event (rename a field) without touching stored events; done in < 1 day with one new class and one test | `schemaVersion` + `EventUpcaster` chain (ADR-003) | `AircraftEventUpcastersTest`, `AircraftHistoryTest` old-schema case |
| QS4 | Maintainability - modifiability | a new consumer needs aircraft data over gRPC; adding a field to the contract must not break existing consumers | proto3 evolution rules, contract test of field numbers/types | `AircraftCatalogContractTest` |
| QS5 | Maintainability - modifiability | change a resilience value (e.g. CB threshold) for an environment without code change | `aisafe.resilience.*` properties / ConfigMap | ADR-005, `OutboundResilienceTest` |
| QS6 | Reliability - fault tolerance | a replica dies while handling a T3 command; the saga still gets exactly one answer and no double reservation | unacked message redelivery, inbox, expected version, outbox orphan take-over | failure experiment 1, `race` test (30 concurrent sagas -> 1 COMPLETED) |
| QS7 | Reliability - fault tolerance | Flight Operations is down for 2 minutes; reads keep working (fallback) and deletes are refused with 503 instead of being wrong | Resilience4j CB + fallback, fail-closed delete check | `aisafe_outbound_fallback_total`, CircuitBreakerOpen alert |
| QS8 | Security - integrity | an AUDITOR or an attacker without a valid token tries to change an aircraft; the change is refused and no event is appended | OAuth2 resource server (signature, issuer, audience, expiry), role matrix, mTLS | `AccessControlMatrixTest`, `OAuth2ResourceServerSupportTest`, Postman (403), TLS handshake without certificate fails |
| QS9 | Security - integrity / accountability | every change of an aircraft can be traced to who did it and when | principal in every event of the append-only store, `/api/v3/aircraft/{id}/events` | audit trail in Postman |

Trade-offs: the shared event store (ADR-001) improves integrity (no double booking) but makes the database a shared dependency of
the replicas (readiness removes pods without it); the hybrid event sourcing (ADR-004) keeps the A1/A2 queries fast and unchanged but
keeps a JPA copy of the current state.
