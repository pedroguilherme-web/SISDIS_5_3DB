# Assignment 3 - Group 5 parameters and variants

## Table 1 - parameters (G = 5)

| Parameter (where used) | Formula | Calculation | Value | Where in the code |
|---|---|---|---|---|
| Minimum turnaround between operations of the same aircraft (WP1 a, T3) | 30 + G min | 30 + 5 | **35 min** | `aisafe.saga.min-turnaround-minutes=35` (aircraft-maintenance-service) |
| Snapshot interval of the aircraft event stream (WP1 c) | N = 5 + (G mod 7) | 5 mod 7 = 5, 5 + 5 | **10 events** | `aisafe.eventsourcing.snapshot-interval=10` |
| Retry - maximum attempts (WP3) | 2 + (G mod 3) | 5 mod 3 = 2, 2 + 2 | **4 attempts** | Flight Operations -> Airports & Routes; AMQP listener retry `max-attempts=4` (airports-routes-service) |
| Circuit Breaker - failure rate threshold (WP3) | 40 + 5 x (G mod 5) % | 5 mod 5 = 0, 40 + 0 | **40 %** | Flight Operations -> Airports & Routes; also used by `OutboundResilience` |
| Circuit Breaker - sliding window size (WP3) | 10 + G calls | 10 + 5 | **15 calls** | idem (the circuit opens when at least 6 of the last 15 calls fail) |
| Timeout (WP3) | 800 + 50 x (G mod 4) ms | 5 mod 4 = 1, 800 + 50 | **850 ms** | idem; `aisafe.resilience.timeout=850ms` |

Worked example (turnaround): CS-TKA arrives at 10:00. A departure at 10:34 is rejected in T3 with
`TURNAROUND_CONFLICT` (the saga compensates T2 and T1); a departure at 10:35 is accepted. Both cases are in the
A3 Postman collection and in `SagaT3ServiceTest`.

Worked example (snapshot): a stream with 27 events has snapshots after events 10 and 20; the current state is
the snapshot of event 20 plus events 21 to 27 (`AircraftHistoryTest.snapshotsEveryTenEvents`).

## Table 3 - variants of group 5

| Dimension | Formula | Variant | Requirement | Responsible step / service |
|---|---|---|---|---|
| R - SFO business rule | 5 mod 3 = 2 | **R2** | runway length: the longest runway of both airports must be >= the minimum runway length of the aircraft model, otherwise rejected in T2 | T2, Airports & Routes. The model value comes from Aircraft & Maintenance (`minimumRunwayLengthMeters`, REST and gRPC) |
| A - breaking change of API v3 | 5 mod 4 = 1 | **A1** | the numeric id of a flight operation is replaced by a flight designator (e.g. `TP1234-20261229`) in path and representations | Flight Operations API v3; the saga messages already carry `flightDesignator` |
| F - second failure experiment | 5 mod 5 = 0 | **F0** | 2 s latency injected in the calls from Flight Operations to Airports & Routes | Airports & Routes (`AISAFE_FAULT_LATENCY_MS`) |
| D - deployment and contracts | 5 mod 2 = 1 | **D1** | Blue-Green deployment of Flight Operations; message contract = replies of Airports & Routes to the orchestrator (T2) | Flight Operations / Airports & Routes (Pact `sfo-orchestrator-airports-routes-t2.json`) |
| Q - quality characteristics | 5 mod 4 = 1 | **Q1** | Performance efficiency (time behaviour) and Maintainability (modifiability), plus two chosen: Reliability (fault tolerance) and Security (integrity) | see `ASSIGNMENT3_QUALITY_ISO25010.md` |

Group of 4 students: also HPA of at least one service (Aircraft & Maintenance, `k8s/aircraft-maintenance/hpa.yaml`)
and one internal synchronous interaction with gRPC (Aircraft Catalog, ADR-007).
