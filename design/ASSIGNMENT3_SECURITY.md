# Assignment 3 - WP4 Security (Aircraft & Maintenance)

## Authentication
* **Kubernetes / production (`OAUTH2_ENABLED=true`)**: Keycloak (realm `aisafe`, `k8s/infra/keycloak/realm-aisafe.json`) issues the
  JWT access tokens. The service is an OAuth2 resource server and validates each token locally: signature with the realm keys
  (JWKS), issuer, audience `aircraft-maintenance-service` and expiry (`OAuth2ResourceServerSupport`). Roles come from
  `realm_access.roles`; the principal is `preferred_username`, and it is written in every event of the event store.
* **Local legacy mode** (default, A1/A2): `/api/auth/login` issues HS256 tokens with the same roles. `/api/auth/**` is closed
  when OAuth2 is enabled.

### Flows
1. User -> Keycloak (password grant from Postman client `aisafe-postman`, or authorization code in a UI) -> access token ->
   API call with `Authorization: Bearer`.
2. Service -> service (client credentials): `ServiceTokenProvider` gets a token for client `aircraft-maintenance-service`
   (role `SERVICE`), keeps it until 30 s before expiry, and the `FlightServiceHttpClient` adds it to every call.
3. gRPC: the caller sends `authorization: Bearer <client-credentials token>` in the metadata; `GrpcServerLifecycle` validates it.

### User token vs service token
| Interaction | Token | Why |
|---|---|---|
| Aircraft -> Airports & Routes, compatible routes of an aircraft for a user | user token propagated | the answer is for that user; the callee can apply the user's rights and audit him |
| Aircraft -> Flight Operations, flight hours / "has flights" | service token (client credentials) | the service needs the data for its own rule (delete check, utilisation), whatever the user may see; works also in scheduled jobs |
| Orchestrator -> Aircraft (T3 over AMQP) | no token in the message; the broker connection is authenticated (user/password from a Secret, TLS) and the command carries `requestedBy` | AMQP has no per-message bearer; the requester is written in the event store as principal |
| Consumers -> gRPC Aircraft Catalog | service token | internal call |

## Access-control matrix (role x endpoint)
`ADMIN` inherits every role. `FLIGHT_PLANNER` inherits ATCC and BACKOFFICE_OPERATOR; `MAINTENANCE_ENGINEER` inherits
MAINTENANCE_TECHNICIAN and MAINTENANCE_SUPERVISOR. `AUDITOR` has every GET and nothing else.

| Endpoint | ADMIN | FLIGHT_PLANNER | MAINTENANCE_ENGINEER | AUDITOR | SERVICE | none |
|---|---|---|---|---|---|---|
| `GET /api/aircrafts`, `/api/aircrafts/{id}` | yes | yes | - | yes | - | - |
| `POST/PATCH/DELETE /api/aircrafts...` | yes | yes | - | - | - | - |
| `GET /api/aircraftModels`, `/{name}/image` | yes | yes | - | yes | - | - |
| `POST/PATCH/DELETE /api/aircraftModels...` | yes | yes | - | - | - | - |
| `GET /api/aircraftModels/{name}` | yes | yes | yes | yes | yes | legacy mode only |
| `GET /api/maintenance/...` | yes | partly (cost, hours, ongoing, due) | yes | yes | - | - |
| `POST/PATCH/DELETE /api/maintenance/...` | yes | - | yes | - | - | - |
| `GET /api/v2/fleet/**` (CQRS) | yes | yes | yes | yes | yes | - |
| `GET /api/v3/aircraft/{id}/state`, `/events` | yes | yes | yes | yes | yes | - |
| `POST /api/v3/admin/projections/fleet/rebuild` | yes | - | - | - | - | - |
| `GET /api/admin/dlq`, `POST .../reprocess` | yes | - | - | - | - | - |
| `/actuator/health/**`, `/actuator/prometheus` | yes | yes | yes | yes | yes | yes (probes, scraping) |
| other `/actuator/**` | yes | - | - | yes | - | - |

Tested by `AccessControlMatrixTest` and the A3 Postman collection (auditor read-only, fleet without token refused).

## Encryption in transit
* Profile `tls`: HTTPS with **client certificate required** (`server.ssl.client-auth=need`, TLS 1.3) and the outbound HTTP
  client presents the service certificate (`aisafe.tls.client-bundle`). gRPC uses the same certificates (`ClientAuth.REQUIRE`).
* RabbitMQ: AMQPS on 5671 (`spring.rabbitmq.ssl.enabled=true`), the broker verifies the peer (`ssl_options.verify=verify_peer`).
* Probes and Prometheus stay on a separate plain port (9090) inside the pod, because the kubelet has no client certificate.
* Checked locally: without a client certificate the TLS handshake fails (`certificate required`); with a certificate of the
  group CA the API answers 200.

## Certificate management
`scripts/pki/create-pki.sh` creates the private CA of the group ("AISafe G05 Root CA", 10 years) and one certificate per
service (1 year, serverAuth + clientAuth, SANs with the Kubernetes DNS names), as PKCS12 keystores plus one truststore with
only the CA. `scripts/pki/create-k8s-secrets.sh` puts them in Secrets (`<service>-tls`, `rabbitmq-tls`). Renewal: run the
script again (the CA is kept) and restart the pods. Nothing is in Git (`.gitignore`: `pki-out/`, `*.p12`, `*.key`).

## Secrets
No credential is in the repository: `application.properties` reads `JWT_SECRET`, `P2P_JWT_SECRET`, `RABBITMQ_USERNAME`,
`RABBITMQ_PASSWORD`, `OAUTH2_CLIENT_SECRET`, `DATABASE_*` from the environment. In Kubernetes they come from Secrets created by
`scripts/k8s/create-secrets.sh` with random values; the Keycloak realm uses `${...}` placeholders for client secrets and demo
passwords. Test-only values live in `src/test/resources/config/application.properties`.
Known limitation: the legacy demo users of A1 (Bootstrap) still have fixed passwords; they are only for the local mode.
