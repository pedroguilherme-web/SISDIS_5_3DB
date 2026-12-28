# ADR-007: gRPC for the internal Aircraft Catalog interaction

- **Status:** Accepted
- **Date:** 2026-12-28
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context
Groups of 4 must re-implement one internal synchronous interaction with gRPC, with the Protocol Buffers contract in the
contract tests. Airports & Routes calls `GET /api/aircraftModels/{name}`, and the SFO orchestrator needs the minimum runway
length of the model of an aircraft for the T2 command (rule R2).

## Decision
* `aircraft_catalog.proto` (package `aisafe.aircraft.v1`): `GetAircraftModel` and `GetAircraft` (aircraft + model with
  `minimum_runway_length_meters`). Server: Netty on port 9091 (9091-9093 locally), bearer token in the metadata, mTLS with the
  `tls` profile.
* Message classes generated with protoc 25 (`scripts/grpc/generate.sh`); the service descriptor/stub class is written by hand
  because the grpc-java code generator is not part of this Maven build.
* Contract test: field numbers and types of every message the consumers use, plus interactions run against the real server.

## Alternatives considered
1. **Keep REST**: simpler, but does not meet the group-of-4 requirement and has no schema-level compatibility check.
2. **gRPC for T3**: T3 must go through the broker (A3 WP1), so it cannot be synchronous.
3. **Spring gRPC starter**: not used; plain grpc-java is enough for two unary methods.

## Consequences
* Binary, typed contract; breaking changes are caught by the contract test; new fields are added with new numbers only.
* Consumers must generate their stubs from the `.proto`; the HTTP endpoint stays for A1/A2.
