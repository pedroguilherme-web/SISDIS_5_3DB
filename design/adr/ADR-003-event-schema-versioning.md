# ADR-003: Event schema versioning with upcasters

- **Status:** Accepted
- **Date:** 2026-12-26
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context

Events in `aircraft_event_store` are immutable and stay forever. When the payload of an event changes (a field renamed or added), old events still have the old format and must still be readable, for example by the temporal query.

## Decision

- Each event row has a `schemaVersion`. New events are written with `AircraftEventUpcasters.CURRENT_SCHEMA_VERSION` (now 1).
- On read, the payload goes through a chain of `EventUpcaster` (one per event type and from-version) until the current version. Then it is turned into the Java payload.
- Two upcasters for the same type and version are a startup error.

## Alternatives considered

1. **Migrate (rewrite) old events:** breaks the rule that the store is append-only and loses the original audit data.
2. **Keep many payload classes (V1, V2, ...) in the code:** every reader would need to know all versions.
3. **Weak schema (tolerant reader only):** works for added fields, not for renamed or changed fields.

## Consequences

- Old events are never changed and are still readable.
- The audit trail (`/api/v3/aircraft/{id}/events`) shows the payload already upcast and the original `schemaVersion`.
- Each change of an event needs one new upcaster and one test.
