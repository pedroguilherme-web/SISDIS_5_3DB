# Airports & Routes Service — P2

## CQRS read models

Routes also expose CQRS endpoints: commands are available under
`/api/v1/routes`, while `GET /api/v2/routes` queries the separate
`route_read_model` projection. Route commands publish events to the durable
`aisafe.routes.events` exchange using `routes.route.changed`; each instance
consumes from its own durable queue (`aisafe.airports.instance1.routes-read`
or `aisafe.airports.instance2.routes-read`). Create, update, deactivate and
delete events update the projection asynchronously, with stale events ignored
and deleted routes retained as tombstones but excluded from queries.

## Two isolated instances

Each profile uses its own in-memory H2 database and distinct durable RabbitMQ
queues. Distinct queues ensure both instances receive the same published
airport and route events rather than competing for messages on one shared queue:

Run these commands from the repository root with Java 21 installed, in separate
terminals:

```bash
JWT_SECRET='<base64-key-with-at-least-32-bytes>' \
P2P_JWT_SECRET='<a-different-base64-key-with-at-least-32-bytes>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance1

JWT_SECRET='<base64-key-with-at-least-32-bytes>' \
P2P_JWT_SECRET='<a-different-base64-key-with-at-least-32-bytes>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance2
```

Instance 1 listens on port `8092` with database `airports_routes_db_1`;
instance 2 listens on `8093` with database `airports_routes_db_2`. Configure
`RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`, and
`RABBITMQ_PASSWORD` for the broker. Messaging is disabled by default so the
service remains runnable in a local environment without RabbitMQ.

For a local H2 Console on instance 1, start it with the `h2-console` profile:

```bash
JWT_SECRET='<base64-key-with-at-least-32-bytes>' \
P2P_JWT_SECRET='<a-different-base64-key-with-at-least-32-bytes>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance1,h2-console
```

Open `http://localhost:8092/h2-console` and connect with JDBC URL
`jdbc:h2:mem:airports_routes_db_1`, username `admin`, and password `admin`.
This profile binds the server to `127.0.0.1`; do not enable it for deployment.

## P2 final run instructions

Install JDK 21 and start RabbitMQ only when AMQP scenarios are needed.
The following commands use two isolated H2 databases and one peer per instance:

```bash
JWT_SECRET='<base64-32-byte-key>' \
P2P_JWT_SECRET='<base64-32-byte-key>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance1
```

```bash
JWT_SECRET='<base64-32-byte-key>' \
P2P_JWT_SECRET='<base64-32-byte-key>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance2
```

Use the same `JWT_SECRET` and `P2P_JWT_SECRET` in both replicas. The P2P
peer configuration is `peer-id=url`; instance 1 points to `8093` and instance
2 points to `8092`. Forwarding stops after receiving `X-Peer-Forwarded: true`,
uses 2-second connect/read timeouts and continues gracefully after `404` or
network failure.

| Resource | Instance 1 | Instance 2 |
|---|---|---|
| API | http://localhost:8092 | http://localhost:8093 |
| Swagger | http://localhost:8092/swagger-ui/index.html | http://localhost:8093/swagger-ui/index.html |
| H2 | `airports_routes_db_1` | `airports_routes_db_2` |
| Airport queue | `aisafe.airports.instance1.airport-read` | `aisafe.airports.instance2.airport-read` |
| Route queue | `aisafe.airports.instance1.routes-read` | `aisafe.airports.instance2.routes-read` |

The command API remains available at both `/api/airports` and
`/api/v1/airports`. The CQRS read endpoint is `GET /api/v2/airports`.
Import `airports-routes-p2.postman_collection.json` and run Login
before the write and query requests. The collection includes tests for:
- Authentication (login & token extraction)
- CQRS airport write (`/api/v1/airports`) & read model query (`/api/v2/airports`)
- P2P forwarding & cluster 404 loop prevention
- AMQP status update event publication
- P2P local hit, remote hit, forwarded-loop prevention and global 404
- Event projection persistence, replay idempotence, stale-event rejection and delete tombstones

## CQRS read model for airports

Airport commands and queries are deliberately exposed through separate paths:

* Commands use `POST`, `PATCH` and `DELETE` under `/api/airports`.
* Queries use `GET /api/v2/airports`.
* The command side stores the aggregate in the normal airport write model.
* The query side stores a separate `airport_read_model` JPA entity.
* When AMQP is enabled, successful airport commands publish
  `AirportRegistered`, `AirportStatusUpdated` or `AirportDetailsUpdated` events
  to the `aisafe.airports.events` topic exchange.
* The projection listener consumes the `airports.airport.changed`
  routing key and updates only the read model.

Each event contains `eventId`, `correlationId`, `eventType`, `iataCode` and
`occurredAt`. The AMQP message also carries `correlationId`, `eventType` and
`aggregateId` as message properties.

The instances use distinct durable queues:

* Instance 1: `aisafe.airports.instance1.airport-read`
* Instance 2: `aisafe.airports.instance2.airport-read`

For a local P2 demonstration, enable AMQP and start RabbitMQ first:

```bash
AMQP_ENABLED=true JWT_SECRET='<base64-jwt-key>' P2P_JWT_SECRET='<base64-p2p-key>' \
bash ./mvnw -pl airports-routes-service spring-boot:run \
  -Dspring-boot.run.profiles=jpa,instance1
```

Create or update an airport, wait briefly for the event to be consumed, and
query `GET /api/v2/airports?name=LIS` with a valid JWT. A broker outage does not
block the command endpoint, but the read model will remain temporarily stale
until the event is redelivered; this is eventual consistency.

## Assignment 3

| Requisito | Onde |
|---|---|
| SFO Saga passo T2 (rota, aeroportos, certificação, regra R2, slot por hora) com compensação e idempotência | `saga/`, `docs/assignment3-f0-gaum.md` |
| Contrato D1 (respostas T2) e par HTTP Flight Operations -> Airports & Routes (Pact) | `src/test/resources/pacts/`, `T2MessagePactProviderTest`, `HttpProviderPactTest` |
| Experiência F0 (2 s de latência) | `AISAFE_FAULT_LATENCY_MS`, `FaultInjectionLatencyInterceptor` |
| Logs JSON com traceId e sagaId, Prometheus, readiness com DB e RabbitMQ | `logback-spring.xml`, `application.properties` (management) |
| OAuth2 resource server (Keycloak), papéis ADMIN / FLIGHT_PLANNER / MAINTENANCE_ENGINEER / AUDITOR | `OAuth2ResourceServerConfig` (`OAUTH2_ENABLED=true`, `JWT_ISSUER_URI`, `JWT_AUDIENCE`) |
| mTLS e TLS do RabbitMQ | perfil `tls` (certificados da CA do grupo, `scripts/pki/create-pki.sh`) |
| PostgreSQL + Flyway, Kubernetes, imagem Docker não-root, catálogo e OpenAPI | perfil `k8s`, `k8s/`, `Dockerfile`, `catalog-info.yaml`, `src/main/resources/openapi.yaml` |

Variáveis obrigatórias (sem segredos no Git): `JWT_SECRET`, `P2P_JWT_SECRET`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`
(e `BOOTSTRAP_ADMIN_USERNAME` / `BOOTSTRAP_ADMIN_PASSWORD` para o admin local).

Integração com o Aircraft & Maintenance:
* o valor da regra R2 (`minimumRunwayLengthMeters`) vem do modelo do avião: `GET /api/aircraftModels/{name}` (campo
  `minimumRunwayLengthMeters`) ou gRPC `aisafe.aircraft.v1.AircraftCatalog/GetAircraftModel` (porta 9091);
* com OAuth2 ativo no Aircraft & Maintenance, `HttpAircraftsServiceClient` tem de enviar um token client-credentials
  (cliente `airports-routes-service` do realm `aisafe`); no modo local (legacy) o pedido continua sem token.
