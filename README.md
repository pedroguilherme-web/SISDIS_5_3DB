# AISafe

A RESTful backend for aviation safety management - aircraft, airports, flight routes, and maintenance records.

## About

AISafe is designed to manage the operational data of an airline organisation. It provides a structured API that any frontend (web or mobile) can consume to:

- Register and track **aircraft models** and individual **aircraft** instances across their full lifecycle
- Manage **airport** information including runways, facilities, certifications, and operational status
- Define and maintain **flight routes** between airports, including history of changes
- Schedule and record **maintenance** operations with templates, parts inventory, and technician notes

The system is built around **role-based access control** with five distinct roles:

| Role                   | Description                                        |
|------------------------|----------------------------------------------------|
| Admin                  | Full system access                                 |
| Backoffice Operator    | Airport and aircraft management                    |
| ATCC                   | Air Traffic Control - route and airport visibility |
| Maintenance Technician | Record maintenance operations                      |
| Maintenance Supervisor | Manage parts, templates, and maintenance oversight |

Domain endpoints are protected by **JWT** and role-based access control; login is public.
Responses use **HAL** (HATEOAS) links to related resources.

## Tech Stack

| Layer       | Technology                                           |
|-------------|------------------------------------------------------|
| Language    | Java                                                 |
| Framework   | Spring Boot                                          |
| Persistence | Spring Data JPA + Hibernate + H2 (in-memory)         |
| Security    | Spring Security + JWT                                |
| API style   | REST + HATEOAS (Spring HATEOAS)                      |
| API docs    | SpringDoc OpenAPI (Swagger UI)                       |
| Validation  | Jakarta Validation + Hibernate Validator             |
| Utilities   | Lombok                                               |
| Build       | Maven (wrapper included - no local install required) |

## Architecture

Requests flow through three layers within each bounded context:

```
                         HTTP Request
                               │
                               ▼
┌─────────────────────────────────────────────────────────────┐
│                      infrastructure/                        │
│   Controllers, JPA adapters, filters, Spring Security config│
│   AirportController, RouteController, etc.                  │
└──────────────────────────────┬──────────────────────────────┘
                               │
                               ▼
┌─────────────────────────────────────────────────────────────┐
│                       application/                          │
│              One Use Case class per user action             │
│   RegisterAirportUseCase, CreateRouteUseCase, etc.          │
└──────────────────────────────┬──────────────────────────────┘
                               │
                               ▼
┌─────────────────────────────────────────────────────────────┐
│                         domain/                             │
│         Entities, value objects, repository interfaces      │
│   Airport, Route, Aircraft, MaintenanceRecord, etc.         │
└─────────────────────────────────────────────────────────────┘
```

Each bounded context follows this same three-layer structure. Cross-cutting concerns live in `shared`:

```
src/main/java/aisafe/
├── AisafeApplication.java
├── aircrafts/
│   ├── domain/          # Aircraft, AircraftModel, RegistrationNumber, etc.
│   ├── application/     # RegisterAircraftUseCase, ListAircraftUseCase, etc.
│   └── infrastructure/
│       ├── persistence/ # JPA entities, mappers, Spring Data repos, JPA adapters
│       └── ...          # AircraftController, AircraftModelController
├── airports/
│   ├── domain/          # Airport, Runway, IataCode, AirportStatus, etc.
│   ├── application/     # RegisterAirportUseCase, SearchAirportUseCase, etc.
│   └── infrastructure/
│       ├── persistence/ # JPA entities, mappers, Spring Data repos, JPA adapters
│       └── ...          # AirportController
├── routes/
│   ├── domain/          # Route, RouteHistory, RouteRepository, etc.
│   ├── application/     # CreateRouteUseCase, SearchRoutesUseCase, etc.
│   └── infrastructure/
│       ├── persistence/ # JPA entities, mappers, Spring Data repos, JPA adapters
│       └── ...          # RouteController
├── flights/
│   ├── domain/          # ScheduledFlight, FlightStatus, ScheduledFlightRepository, etc.
│   ├── application/     # ScheduledFlightUseCase, ImportFlightsUseCase, etc.
│   └── infrastructure/
│       ├── persistence/ # JPA entities, mappers, Spring Data repos, JPA adapters
│       └── ...          # FlightController
├── maintenance/
│   ├── domain/          # MaintenanceRecord, MaintenancePart, MaintenanceTemplate, etc.
│   ├── application/     # CreateMaintenanceRecordUseCase, etc.
│   └── infrastructure/
│       ├── persistence/ # JPA entities, mappers, Spring Data repos, JPA adapters
│       └── ...          # MaintenanceController
├── security/
│   ├── domain/          # User, Role, UserRepository
│   ├── application/     # AuthenticateUserUseCase, JwtService, etc.
│   └── infrastructure/  # JwtAuthenticationFilter, AuthController, SecurityConfig
└── shared/
    ├── domain/          # DomainException, DuplicateResourceException, ConcurrencyException, PaginatedResult
    ├── application/     # UseCase (base interface + annotations)
    └── infrastructure/  # GlobalExceptionHandler, OpenApiConfig, Bootstrap, etc.
```

## Getting Started

Before the first startup, configure a JWT signing key and the initial administrator
credentials. The bootstrap account is created only when the user database is empty.

```bash
export JWT_SECRET="$(openssl rand -base64 32)"
export BOOTSTRAP_ADMIN_USERNAME='admin'
export BOOTSTRAP_ADMIN_PASSWORD='<strong-unique-password>'
./mvnw spring-boot:run
```

On first startup, the application creates the configured administrator account if the user
database is empty. Once running:

| Resource     | URL                                         |
|--------------|---------------------------------------------|
| Swagger UI   | http://localhost:8080/swagger-ui/index.html |
| OpenAPI spec | http://localhost:8080/v3/api-docs           |
| HTML docs    | http://localhost:8080/docs.html             |
The H2 console is not exposed. To create additional users or assign roles, authenticate as
the bootstrap administrator and use `POST /api/auth/register`; public registration is
disabled to prevent self-assignment of privileged roles.

Authenticate via `POST /api/auth/login` to receive a JWT token, then pass it as `Authorization: Bearer <token>` on subsequent requests.

## Testing

JUnit tests are organised to mirror the same three-layer structure as the source code:

```
src/test/java/aisafe/
├── aircrafts/
│   ├── domain/          # Entity and value object rules (AircraftTest, RegistrationNumberTest, etc.)
│   ├── application/     # Use case behaviour with mocked repositories
│   └── infrastructure/  # Controller slice tests (MockMvc)
├── airports/            # (same pattern)
├── routes/              # (same pattern)
├── flights/              # (same pattern)
└── maintenance/         # (same pattern)
```

To run all tests:

```bash
./mvnw test
```

## Team Tooling

### Diagram Generation

PlantUML `.puml` files live in `puml/` subfolders within each work package. To generate the corresponding `.svg` files:

```bash
# Unix / macOS (requires plantuml on PATH)
bash scripts/generate-svg.sh

# Windows
scripts/generate-svg.ps1
```

Use the `-l` flag to preview which files would be converted without actually generating them.

## Documentation

Full internal documentation - use cases, glossary, FURPS+, domain model, Postman collection, and client Q&A - is available at [`docs/README.md`](docs/README.md).

## Assignment 3 - deployment from scratch (Kubernetes)

Requirements: Docker, kubectl, minikube (or kind), openssl, keytool (JDK 21).

```bash
minikube start --cpus=4 --memory=8g
minikube addons enable metrics-server
./scripts/k8s/deploy.sh          # CA + TLS secrets, random secrets, infrastructure, images and the 3 services
```

What `deploy.sh` creates in namespace `aisafe`: PostgreSQL of Aircraft & Maintenance, RabbitMQ (TLS), Keycloak (realm
`aisafe`), OpenTelemetry collector, Jaeger, Prometheus (with the A3 alerts), Grafana (dashboard), Loki and Fluent Bit,
PostgreSQL of each service, the Aircraft & Maintenance Deployment (3 replicas, HPA 2-6), Airports & Routes (2 replicas)
and Flight Operations with the SFO Saga orchestrator (2 replicas). Generated passwords are in `pki-out/secrets.env`
(ignored by Git). Port-forward commands are printed at the end.

Tokens for Postman: `./scripts/load-test/token.sh planner1` (or admin1, engineer1, auditor1) after
`kubectl -n aisafe port-forward svc/keycloak 8180:8080`.

Load test and HPA evidence: `./scripts/load-test/run-hpa-test.sh` (needs k6).

CI/CD: `.github/workflows/aircraft-maintenance.yml` (build, tests, contract tests, Newman, image to GHCR, deploy to kind).
Design documents of Assignment 3: `design/README.md` (section "Assignment 3 documents") and `design/adr/`.

Run the SFO Saga locally: IntelliJ compound "A3 Sistema completo (SFO)" (3 Aircraft replicas with `shared-db`,
Airports & Routes with `jpa,instance1` and `AMQP_ENABLED=true`, Flight Operations), then the Postman folder
"A3 · 10. SFO Saga completa". Flight Operations and Aircraft & Maintenance must have the same `JWT_SECRET`.
