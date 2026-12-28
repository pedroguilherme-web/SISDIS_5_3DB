# GAUM Saga - "Ground Aircraft for Unscheduled Maintenance" (choreography, designed, not implemented)

Trigger: an **unscheduled** maintenance record is created for an aircraft instance (Aircraft & Maintenance).
Result: the aircraft is `GROUNDED`, every future flight operation assigned to it is `CANCELLED` (no reassignment)
and the departure slots of those operations are released.

There is no coordinator: each service reacts to the domain events of the others (topic exchange `aisafe.saga.gaum`).

## Events, publishers and consumers

| # | Event (routing key) | Publisher | Consumers | Payload |
|---|---|---|---|---|
| 1 | `UnscheduledMaintenanceRecorded` (`gaum.maintenance.recorded`) | Aircraft & Maintenance | Aircraft & Maintenance (same service, grounds the aircraft) | gaumId, recordId, registration, startDate, expectedDuration |
| 2 | `AircraftGrounded` (`gaum.aircraft.grounded`) | Aircraft & Maintenance | Flight Operations | gaumId, registration, groundedAt, reason |
| 3 | `FlightOperationCancelled` (`gaum.flight.cancelled`), one per operation | Flight Operations | Airports & Routes; Aircraft & Maintenance (releases the T3 reservation) | gaumId, flightDesignator, registration, originIata, departureDateTime |
| 4 | `DepartureSlotReleased` (`gaum.slot.released`) | Airports & Routes | Flight Operations (closes the GAUM for that operation) | gaumId, flightDesignator, slotId |
| 5 | `AircraftGroundingFailed` (`gaum.aircraft.grounding-failed`) | Aircraft & Maintenance | nobody needs to compensate (nothing happened yet); alert | gaumId, registration, reason |

## Local transactions and compensations

| Service | Local transaction | Compensation | Notes |
|---|---|---|---|
| Aircraft & Maintenance | L1: store the maintenance record + append `MaintenanceRecorded` and `AircraftGrounded` (status INACTIVE = grounded) to the aircraft stream, in one transaction with the outbox row | L1': if grounding is not possible (aircraft removed), publish `AircraftGroundingFailed` | pivot: once the aircraft is grounded the saga goes forward only |
| Flight Operations | L2: cancel every future operation of the aircraft (status `CANCELLED`) | none - cancelling is the safe direction; a failure is retried (retriable transaction) | idempotent by (gaumId, flightDesignator) |
| Airports & Routes | L3: release the departure slot of each cancelled operation | none (retriable) | idempotent by (gaumId, slotId), same inbox as T2 compensation |
| Aircraft & Maintenance | L4: release the T3 reservation of each cancelled operation (`ReservationReleased`) | none (retriable) | reuses the T3 compensation code |

Return to service is a separate business action (`AircraftReturnedToService`), not a compensation.

## Sequence diagram

```mermaid
sequenceDiagram
    autonumber
    actor Eng as Maintenance engineer
    participant AM as Aircraft & Maintenance
    participant MQ as RabbitMQ (aisafe.saga.gaum)
    participant FO as Flight Operations
    participant AR as Airports & Routes
    Eng->>AM: POST /api/maintenance/records (type UNSCHEDULED)
    AM->>AM: L1 record + AircraftGrounded in event store + outbox (1 transaction)
    AM-->>MQ: AircraftGrounded
    MQ-->>FO: AircraftGrounded
    FO->>FO: L2 cancel future operations of the aircraft
    loop each cancelled operation
        FO-->>MQ: FlightOperationCancelled
        MQ-->>AR: FlightOperationCancelled
        AR->>AR: L3 release departure slot
        AR-->>MQ: DepartureSlotReleased
        MQ-->>AM: FlightOperationCancelled
        AM->>AM: L4 release T3 reservation (ReservationReleased)
        MQ-->>FO: DepartureSlotReleased
    end
```

## What is already in Aircraft & Maintenance

* Grounding is recorded as `AircraftGrounded` (change to INACTIVE) and `AircraftReturnedToService` (change back)
  in the aircraft stream; maintenance events (`MaintenanceRecorded`, `MaintenanceCompleted`, `MaintenanceCanceled`).
* The T3 compensation (release of a reservation) is the code L4 would call.
* The outbox makes "change the state and publish the event" atomic, which choreography needs.

## Choreography (GAUM) vs orchestration (SFO)

| | SFO (orchestrated) | GAUM (choreographed) |
|---|---|---|
| Who decides the next step | the orchestrator in Flight Operations | each service, from the events it receives |
| Steps and order | fixed, with a pivot and compensations in reverse order; must stop at the first rejection | one fan-out: grounding causes N cancellations; no step can reject the grounding |
| Compensations | needed (T1, T2, T3 must be undone when T3 or T4 fails) | not needed after the pivot: every step is retriable and goes forward |
| State | persisted by the orchestrator (resume after restart) | spread over the services; each keeps an inbox by gaumId |
| Coupling | services know only the orchestrator's commands | services know the events of the others |
| Why it fits | the user waits for one answer (scheduled or rejected) and the order matters (slot before aircraft) | it is a reaction to a fact that already happened; adding a new reaction (e.g. notify crew) only adds a consumer |
