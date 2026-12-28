# ADR-004: Hybrid event sourcing - event store as source of truth, read models as projections

- **Status:** Accepted
- **Date:** 2026-12-28
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context
A3 asks that the aircraft state is derived from an append-only stream, that the CQRS read models of A2 are fed by projections
of that stream and can be rebuilt by replay. The A1/A2 use cases (search, models, maintenance joins) are written against a JPA
`aircraft` table and are covered by ~550 tests.

## Decision
* Every change of an aircraft is appended to `aircraft_event_store` (expected version) in the same transaction as the change;
  history, temporal query, T3 checks and the audit trail read only the stream.
* The fleet read model (`aircraft_read_model`) is a projection of the stream: `FleetEventStreamProjection` reads the store from a
  checkpoint every second and applies events in order, guarded by the last applied stream version per row (idempotent, never
  goes back). `POST /api/v3/admin/projections/fleet/rebuild` deletes it and replays every event.
* The JPA `aircraft` table is kept as a current-state copy for the A1/A2 queries (hybrid), written in the same transaction.
* Grounding is `AircraftGrounded` (status INACTIVE, the grounded state of the A1 domain) and `AircraftReturnedToService`.

## Alternatives considered
1. **Full event sourcing (no JPA aircraft table)**: purest, but every A1 query would need a new projection and most tests would
   be rewritten; too risky for the time available.
2. **Feed the read model only from the AMQP events (A2)**: no replay from the source of truth; the rebuild would read the JPA table.
3. **Global sequence column for the checkpoint**: exact, but JPA has no portable generated non-id column; the time checkpoint
   with a 5 s window plus the version guard gives the same result for our load.

## Consequences
* The read model can be dropped and rebuilt at any time; flight hours (from Flight Operations events) are kept during a rebuild.
* Two writes per change (JPA row + event) in one ACID transaction; a projection lags at most ~1 s.
* Limitation (documented in the report): the JPA table is still updated in place; it is not used for history or T3.
