# ADR-001: Shared Event Store per Microservice Across Replicas

- **Status:** Accepted
- **Date:** 2026-12-13
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context

In Assignment 1 and Assignment 2, each replica of `aircraft-maintenance-service` (`8081`, `8082`, `8083`) owned its own isolated in-memory database (`database-per-instance`), relying on HTTP peer forwarding for misses and AMQP events for eventual consistency of projections.

However, Assignment 3 introduces:
1. **Event Sourcing** for the `Aircraft` aggregate, requiring strict ordering of immutable events per stream and **optimistic concurrency control** (`expectedVersion`) across concurrent writers.
2. **SFO Saga reservation steps (T3)**, where concurrent sagas hitting different replicas could otherwise reserve the same aircraft for overlapping time windows if each replica held an isolated event stream.

## Decision

We evolve the persistence topology of `aircraft-maintenance-service` from **database-per-instance** to a **shared database-per-service** for the authoritative Event Store (`aircraft_event_store` and `aircraft_snapshots`), while preserving strict **Database-per-Service** isolation between `aircraft-maintenance-service`, `airports-routes-service`, and `flight-operations-service`.

Specifically:
- All replicas of `aircraft-maintenance-service` append to and read from the same service-owned event store schema.
- A composite unique constraint `UNIQUE (stream_id, version)` enforces optimistic concurrency at the storage level: if two replicas attempt to append `version = N + 1` concurrently for the same aircraft stream, one succeeds and the second fails deterministically with a `ConcurrencyException`.
- Periodic snapshots are stored every `N = 10` events (`5 + (G mod 7)` for Group `G = 5`) in `aircraft_snapshots`.
- Read models (`aircraft_read_model`) remain disposable CQRS projections derived from events.

## Alternatives Considered

1. **Keep isolated Event Stores per replica with leaderless P2P reconciliation:**
   - Rejected because optimistic concurrency checks (`expectedVersion`) cannot prevent split-brain concurrent writes across replicas without distributed consensus/locking.
2. **Adopt a dedicated external Event Store (e.g., KurrentDB / Axon Server):**
   - Viable, but using a relational table with `UNIQUE (stream_id, version)` inside PostgreSQL (and H2 for tests) minimizes operational footprint in our Kubernetes cluster while providing full ACID guarantees per stream append.

## Consequences

- **Positive:**
  - True multi-replica optimistic concurrency control on `Aircraft` streams.
  - Reliable prevention of double-booking overlapping flight windows across replicas during concurrent SFO Sagas.
  - Complete, consistent audit trail and temporal query capability (`GET /api/v3/aircraft/{id}/state?at=...`) regardless of which replica serves the request.
- **Negative / Trade-offs:**
  - The service-level database becomes a shared dependency for all replicas of `aircraft-maintenance-service`, requiring readiness probes and connection pool resilience; other microservices still cannot access this database directly.
