# ADR-006: OAuth2 with Keycloak, local token validation and client credentials

- **Status:** Accepted
- **Date:** 2026-12-28
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context
A3 requires an OAuth2 authorisation server, every service as resource server validating tokens locally, the roles ADMIN,
FLIGHT_PLANNER, MAINTENANCE_ENGINEER and AUDITOR, client credentials between services, and no secrets in Git. A1/A2 used a
token issued by the service itself (`/api/auth/login`) and the A2 Postman collections rely on it.

## Decision
* Keycloak realm `aisafe` with the four roles plus `SERVICE`; one confidential client per service (service accounts) and a
  public client for Postman; an audience mapper adds the three service audiences.
* The service validates signature (JWKS), issuer, audience and expiry; roles from `realm_access`/`resource_access`; principal =
  `preferred_username`. Switch: `OAUTH2_ENABLED` (true in Kubernetes, false for the local A1/A2 demo).
* A3 roles are mapped onto the A1 roles with a role hierarchy (FLIGHT_PLANNER > ATCC, BACKOFFICE_OPERATOR;
  MAINTENANCE_ENGINEER > MAINTENANCE_TECHNICIAN, SUPERVISOR; ADMIN > all); AUDITOR is added to every GET rule only.
* Service calls on the service's own behalf use client credentials; calls made for a user propagate the user token.
* The CQRS view `/api/v2/fleet` now requires a token (it was public in A2).

## Alternatives considered
1. **Only propagate the user token**: fails for background work (outbox, scheduled jobs) and gives the callee rights the user
   does not need there.
2. **Token introspection on every request**: one extra call per request; local JWT validation is faster and keeps working
   when Keycloak is briefly down.
3. **API gateway doing all checks**: single point; the A3 zero-trust approach wants each service to validate.

## Consequences
* Two modes to maintain (legacy and OAuth2) until A1/A2 demos are retired.
* Other services calling `GET /api/aircraftModels/{name}` must send a client-credentials token when OAuth2 is on
  (Airports & Routes `HttpAircraftsServiceClient`).
