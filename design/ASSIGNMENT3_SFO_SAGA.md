# Assignment 3 - SFO Saga ("Schedule Flight Operation"), orchestrated by Flight Operations

## Steps

| Step | Service | Type | What it does | Compensation |
|---|---|---|---|---|
| T1 | Flight Operations (local) | compensable | creates the flight operation `PENDING`, identified by the flight designator (variant A1, e.g. `TP1234-20300510`) | flight operation `REJECTED` |
| T2 | Airports & Routes (AMQP) | compensable | route active, airports operational and certified for the model, **rule R2** (longest runway >= `minimumRunwayLengthMeters` of the model), reserves the departure slot | releases the slot |
| T3 | Aircraft & Maintenance (AMQP) | pivot | aircraft AVAILABLE, no maintenance in the window, turnaround of 35 min, reserves the aircraft | releases the reservation (only after a timeout) |
| T4 | Flight Operations (local) | retriable | flight operation `SCHEDULED` | - |

Before T1 the orchestrator reads the model and its minimum runway length from the **gRPC Aircraft Catalog**
(`GetAircraft`, deadline 850 ms). If the catalogue cannot answer, no saga is started (503).

Code: `flight-operations-service/src/main/java/aisafe/saga/` - `SfoSagaOrchestrator` (steps and compensations),
`SfoSagaJpaEntity` (saga state), `FlightOperationJpaEntity` (T1/T4), `AmqpSagaCommandSender`, `SfoReplyListener`,
`SfoResendScheduler`, `GrpcAircraftCatalog`, `FlightOperationV3Controller`.

API: `POST /api/v3/flight-operations` (role ATCC/ADMIN, JWT) answers `202 Accepted` with the flight designator;
`GET /api/v3/flight-operations/{flightDesignator}` shows the operation and the saga (state, failed step, reason code).

## Messages (exchange `aisafe.saga`)

| Message | Routing key | Queue of the participant |
|---|---|---|
| T2 command / compensation | `saga.t2.airports-routes.command` / `.compensate` | `aisafe.saga.t2.airports-routes[.compensate]` |
| T3 command / compensation | `saga.t3.aircraft-maintenance.command` / `.compensate` | `aisafe.saga.t3.aircraft-maintenance[.compensate]` |
| Replies | `saga.t2.response`, `saga.t3.response` | `aisafe.saga.sfo.replies` (orchestrator, shared by its replicas; DLQ `.dlq`) |

Every message carries `traceparent`, `x-trace-id` and `x-saga-id`, so the whole saga is one trace and its logs can be
found by `sagaId`.

## State machine

```mermaid
stateDiagram-v2
    [*] --> STARTED: POST /api/v3/flight-operations
    STARTED --> AWAITING_T2: T1 done, T2 command sent
    AWAITING_T2 --> AWAITING_T3: T2 COMPLETED
    AWAITING_T2 --> REJECTED: T2 REJECTED / compensate T1
    AWAITING_T2 --> COMPENSATING_T2: no answer after 5 attempts
    AWAITING_T3 --> COMPLETED: T3 COMPLETED / T4 (SCHEDULED)
    AWAITING_T3 --> COMPENSATING_T2: T3 REJECTED or no answer
    COMPENSATING_T2 --> REJECTED: T2 COMPENSATED / compensate T1
    COMPLETED --> [*]
    REJECTED --> [*]
```

## Sequence - success and compensation

```mermaid
sequenceDiagram
    autonumber
    actor P as Flight planner
    participant FO as Flight Operations (orchestrator)
    participant AC as Aircraft & Maintenance
    participant MQ as RabbitMQ (aisafe.saga)
    participant AR as Airports & Routes
    P->>FO: POST /api/v3/flight-operations (JWT)
    FO->>AC: gRPC GetAircraft (model, minimum runway)
    FO->>FO: T1 flight operation PENDING + saga state (1 transaction)
    FO-->>P: 202 Accepted (flight designator)
    FO->>MQ: T2 command (after commit)
    MQ->>AR: T2: rule R2, reserve slot
    AR->>MQ: T2 COMPLETED
    MQ->>FO: reply
    FO->>MQ: T3 command
    MQ->>AC: T3: turnaround, maintenance, reserve aircraft
    alt T3 COMPLETED
        AC->>MQ: T3 COMPLETED
        MQ->>FO: reply
        FO->>FO: T4 flight operation SCHEDULED
    else T3 REJECTED (e.g. TURNAROUND_CONFLICT)
        AC->>MQ: T3 REJECTED
        MQ->>FO: reply
        FO->>MQ: T2 compensation
        MQ->>AR: release slot
        AR->>MQ: T2 COMPENSATED
        MQ->>FO: reply
        FO->>FO: compensate T1: flight operation REJECTED
    end
```

## Reliability and idempotency of the orchestrator

* The saga state is written in the same transaction as T1/T4; commands are published **after the commit**, so a reply never
  finds an old state.
* A command without an answer is sent again every 10 s with the **same messageId** (the participants deduplicate by it);
  after 5 attempts the saga compensates. This is also how a saga resumes after the orchestrator restarts.
* Only the answer to the command the saga is waiting for is accepted (state + step + correlationId); duplicates and late
  answers are ignored. The same request (same flight designator) returns the existing saga.
* In Kubernetes the 2 replicas share PostgreSQL and the reply queue, so any replica can continue any saga.

## Tested
* Unit: `SfoSagaOrchestratorTest` (success, T2 rejected, T3 rejected with T2 compensation, duplicates, resend and timeout, validation).
* End to end with RabbitMQ, 3 Aircraft replicas, Airports & Routes and Flight Operations: Postman folder
  "A3 · 10. SFO Saga completa" - TP1234 SCHEDULED; TP2000 to an airport with a 1700 m runway REJECTED in T2
  (`RUNWAY_TOO_SHORT`); TP1235 20 min after TP1234 lands REJECTED in T3 (`TURNAROUND_CONFLICT`) with the slot released.

## Known limitations
* Flight Operations still uses the JWT of A1/A2 (shared secret with Aircraft & Maintenance for the gRPC service token), not Keycloak.
* No Blue-Green deployment (variant D1) and no `Deprecation`/`Sunset` headers on the old flight API yet.
* The synchronous calls of Flight Operations to Airports & Routes from A1 do not use the Resilience4j values of Table 1 yet;
  the saga itself talks to Airports & Routes only through the broker.
