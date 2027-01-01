# ADR-002: SFO Saga step T3 - reservation, compensation and countermeasures

- **Status:** Accepted
- **Date:** 2026-12-26
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context

Step T3 of the SFO Saga reserves an aircraft for a flight. Sagas have no isolation (ACD, not ACID): two sagas can run at the same time for the same aircraft, messages can arrive twice (at-least-once) or out of order, and the command can be handled by any of the 3 replicas.

## Decision

- T3 is a **compensable** step. The compensation releases the reservation (`ReservationReleased`) and is idempotent.
- Communication is asynchronous through RabbitMQ (`aisafe.saga` exchange), with the same message style as T2 of Airports & Routes. The command and compensation queues are shared by the replicas (competing consumers).
- Countermeasures:
  - **Version file / optimistic lock:** the aircraft stream version is read before the checks and used as expected version on append. A concurrent saga fails and is retried.
  - **Idempotent inbox** by `messageId` (`saga_t3_inbox`), so duplicates get the stored reply.
  - **Late command after compensation** is rejected (`SAGA_ALREADY_COMPENSATED`).
  - **Reread values:** rules (status, maintenance, turnaround) are read in the same transaction as the append.
- Turnaround is a property (`aisafe.saga.min-turnaround-minutes=35`, group 5).
- Invalid messages go to a DLQ with an admin endpoint to inspect and reprocess them.

## Alternatives considered

1. **Pessimistic lock (SELECT ... FOR UPDATE) on the aircraft:** it works, but it blocks other replicas while a saga is checked. The event store already has `UNIQUE (stream_id, version)`, so optimistic concurrency needs nothing new.
2. **Semantic lock with a PENDING reservation and a second confirm step:** more messages and states. The reservation is only one step, so it was not needed.
3. **Synchronous HTTP/gRPC for T3:** the orchestrator would wait for the service, and messages would be lost if the service is down. With RabbitMQ the command stays in the queue.

## Consequences

- No double booking between replicas (tested with 30 concurrent sagas: 1 COMPLETED).
- Retries are safe because of the inbox.
- The orchestrator must handle `REJECTED` by compensating the previous steps (T2), and must send a `T3Compensation` when a later step fails.
- The maintenance check assumes `expectedDuration` is in minutes and dates are UTC. This must stay the same if the maintenance model changes.
