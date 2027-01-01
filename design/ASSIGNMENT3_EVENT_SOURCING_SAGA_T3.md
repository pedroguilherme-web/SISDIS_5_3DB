# Assignment 3 - Event Sourcing and SFO Saga step T3 (Aircraft & Maintenance)

Author: Martim Alves (1240690) - Group 5 - `aircraft-maintenance-service`

Group 5 values used here: snapshot every **N = 10** events, minimum turnaround **35 min**.

## 1. Event sourcing of the Aircraft aggregate

| Item | Where |
|------|-------|
| Event store (append only) | table `aircraft_event_store`, `UNIQUE (stream_id, version)` |
| Snapshots every 10 events | table `aircraft_snapshots` |
| Append with expected version | `AircraftEventStore.append(...)` - a stale version throws `ConcurrencyException` |
| Rebuild state | `AircraftHistory` (snapshot + events after it) |
| Principal of each change | column `principal` (JWT user, or `saga:<sagaId>` / `requestedBy` for T3) |
| Schema version + upcasters | `schemaVersion` column, `EventUpcaster`, `AircraftEventUpcasters` |
| Temporal query | `GET /api/v3/aircraft/{registration}/state?at=<ISO-8601>` |
| Audit trail | `GET /api/v3/aircraft/{registration}/events` |

Events of the stream: `AircraftRegistered`, `AircraftUpdated`, `AircraftGrounded` (change to INACTIVE), `AircraftReturnedToService`, `AircraftRemoved`, `MaintenanceRecorded`, `MaintenanceCompleted`, `MaintenanceCanceled`, `AircraftReserved`, `ReservationReleased`. Aircraft created by the seed get their `AircraftRegistered` (and a `MaintenanceRecorded` per pending maintenance) when the service starts.

**Temporal query.** The service takes the last snapshot at or before `at` and applies the events after it up to `at`. The answer has the state, the version, the last event and its principal, and the reservations active at that instant. If `at` is missing, the current state is returned. If `at` is invalid the answer is 400, and if there are no events before `at` it is 404.

**Schema evolution.** Each stored event keeps the schema version it was written with. On read, `AircraftEventUpcasters` runs the chain `v1 -> v2 -> ... -> current` for that event type, so old events are never rewritten (the store stays immutable). The current schema is version 1. The chain is tested with an old event that has a renamed field.

**Read models are projections of the stream.** `FleetEventStreamProjection` reads the event store from its checkpoint every
second and applies the events to `aircraft_read_model` (status, model, seats, range, pending maintenances), skipping events whose
version was already applied. `POST /api/v3/admin/projections/fleet/rebuild` (ADMIN) deletes the read model and replays all
events from scratch. The A2 AMQP projection keeps working too (idempotent), for the database-per-instance mode.

**Limitation (hybrid, ADR-004).** The JPA write model of A1/A2 (`aircraft` table) is kept, and the events are written in the same transaction. The event store is the source of truth for history, temporal queries, the read model and T3. The CRUD screens of A1 still read the JPA table.

## 2. SFO Saga - step T3 (reserve aircraft)

The orchestrator sends T3 through RabbitMQ with the same contract style as T2 (Airports & Routes):

| | Routing key | Queue |
|-|-------------|-------|
| Command | `saga.t3.aircraft-maintenance.command` | `aisafe.saga.t3.aircraft-maintenance` |
| Compensation | `saga.t3.aircraft-maintenance.compensate` | `aisafe.saga.t3.aircraft-maintenance.compensate` |
| Reply | `saga.t3.response` | (orchestrator queue) |
| Invalid messages | - | `aisafe.saga.t3.aircraft-maintenance.dlq` |

Exchange `aisafe.saga` (topic). The saga queues are shared by the 3 replicas (competing consumers), so each command is handled once.

Command `T3Command`: `messageId, sagaId, flightDesignator, operationId, aircraftRegistration, departureDateTime, arrivalDateTime, requestedBy`.

Reply `T3Response`: `status` is `COMPLETED`, `REJECTED` or `COMPENSATED`, plus `reasonCode`, `reservationId` and `traceId`.

**Checks, in order** (`SagaT3Service.process`):
1. The saga was not compensated before. Otherwise the reply is `SAGA_ALREADY_COMPENSATED`.
2. The aircraft exists (`AIRCRAFT_NOT_FOUND`) and is `AVAILABLE` (`AIRCRAFT_NOT_AVAILABLE`).
3. No PLANNED / IN_PROGRESS maintenance overlaps the flight (`MAINTENANCE_DUE`). `expectedDuration` is read as minutes and the dates as UTC.
4. No other active reservation is closer than 35 min before or after (`TURNAROUND_CONFLICT`). Arrival 10:00 means 10:34 is rejected and 10:35 is accepted.

If all pass, the service writes `AircraftReserved` to the aircraft stream and a row in `aircraft_reservation`.

**Compensation** (`SagaT3Service.compensate`) releases the saga's reservation and writes `ReservationReleased`. It is idempotent: a second compensation answers `COMPENSATED` / `NOTHING_TO_RELEASE`.

### Countermeasures (saga has no isolation)

| Anomaly | Countermeasure |
|---------|----------------|
| Two sagas reserve the same aircraft at the same time (lost update) | The stream version is read **before** the checks and the append uses it as expected version. The second saga gets `ConcurrencyException`, the message is retried and the checks run again, now seeing the first reservation. Tested with 30 concurrent sagas on 3 replicas: exactly 1 COMPLETED. |
| Duplicate command (at-least-once delivery) | Inbox table `saga_t3_inbox` by `messageId`: the stored reply is sent again, nothing is reserved twice. |
| Compensation arrives before the command | Inbox remembers the compensation, and the late command is rejected with `SAGA_ALREADY_COMPENSATED`. |
| Dirty read of rules | Aircraft status and maintenance are read inside the same transaction as the append. |
| Poison message | `AmqpRejectAndDontRequeueException` sends it to the DLQ. `GET /api/admin/dlq` lists it and `POST /api/admin/dlq/{queue}/reprocess` republishes it (ADMIN only). |

Trace context: `traceparent` / `x-trace-id` / `x-saga-id` headers are read, put in the MDC and copied to the reply.

## 3. Replicas and database

The event store and the reservations must be the same for all replicas, otherwise optimistic concurrency does not work between replicas (see ADR-001). Profiles:

- `jpa,instanceN,shared-db` - local: one H2 file `./data/aircraft-maintenance-shared` with `AUTO_SERVER=TRUE`
- `postgres` - Kubernetes: `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`

The database is still private to this service (database per service). Each replica's outbox relay publishes only its own rows (`source_instance`), so events are not sent 3 times.

## 4. How to test

1. Start RabbitMQ: `docker compose -f docker-compose-rabbitmq.yml up -d`.
2. Run instance 1, 2 and 3 with the profiles `jpa,instance1,shared-db` (and `instance2`, `instance3`).
3. Postman: import `aircraft-maintenance-service/assignment3-aircraft-maintenance.postman_collection.json` and run it (35 requests, 70 assertions: event sourcing, T3, idempotency, turnaround, compensation, DLQ, auditor role, projection rebuild, metrics). It publishes the T3 messages through the RabbitMQ management API, so the orchestrator is not needed.
4. Unit tests: `AircraftHistoryTest`, `AircraftEventUpcastersTest`, `SagaT3ServiceTest`, `SagaT3AmqpListenerTest`.
