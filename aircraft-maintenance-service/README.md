# Aircraft & Maintenance Service (Autonomous Component)

**Assignments 1, 2 and 3 – Sistemas Distribuídos (LETI-SIDIS)** – Group 5  
**Student:** Martim Alves (1240690)  
**Academic Year:** 2026/2027  

---

## 1. Overview & Domain Boundaries

This component manages:
* **Aircraft Models:** Specifications (range, fuel, speed, passenger capacity) and catalog images.
* **Aircraft Fleet Instances:** Registration numbers, manufacturing dates, operational statuses (`AVAILABLE`, `UNDER_MAINTENANCE`, `INACTIVE`).
* **Maintenance Management:** Maintenance templates (intervals in flight hours and days, task checklists), parts inventory, work orders, turnaround metrics, and maintenance due alerts.

### Distributed Characteristics
* **Autonomous Spring Boot project:** Runs with its own `pom.xml` and isolated dependencies.
* **Zero Shared Database:** Each replica instance runs an independent in-memory H2 database.
* **Multi-Instance Replication (3 Replicas):** Supports parallel execution on distinct ports (`8081`, `8082`, `8083`).
* **Peer-to-Peer HTTP GET Forwarding:** Unicast query propagation across a 3-node cluster. If Instance 1 misses, it checks Instance 2; if Instance 2 misses, it queries Instance 3.
* **Loop Prevention:** Employs the `X-Peer-Forwarded: true` header to prevent infinite circular forwarding.
* **Fault Tolerance:** Graceful handling of network timeouts and offline peer instances.
* **Optimistic Concurrency Control:** Enforced via JPA `@Version` on entities.

---

## 2. Configuration & Ports (3 Instances)

| Instance Profile | Server Port | Database URL | Configured Peers (`peers.urls`) |
| :--- | :--- | :--- | :--- |
| `instance1` | `8081` | `jdbc:h2:mem:aircraft_maintenance_db_1` | `http://localhost:8082,http://localhost:8083` |
| `instance2` | `8082` | `jdbc:h2:mem:aircraft_maintenance_db_2` | `http://localhost:8081,http://localhost:8083` |
| `instance3` | `8083` | `jdbc:h2:mem:aircraft_maintenance_db_3` | `http://localhost:8081,http://localhost:8082` |

---

## 3. How to Run the Instances

From the `aircraft-maintenance-service` directory (or directly via the pre-configured run configurations in IntelliJ):

### Terminal 1 (Start Instance 1 on Port 8081):
```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=instance1
```

### Terminal 2 (Start Instance 2 on Port 8082):
```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=instance2
```

### Terminal 3 (Start Instance 3 on Port 8083):
```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=instance3
```

---

## 4. API Documentation & Health Checks

Once running:
* **Swagger UI (Instance 1):** [http://localhost:8081/swagger-ui/index.html](http://localhost:8081/swagger-ui/index.html)
* **Swagger UI (Instance 2):** [http://localhost:8082/swagger-ui/index.html](http://localhost:8082/swagger-ui/index.html)
* **Swagger UI (Instance 3):** [http://localhost:8083/swagger-ui/index.html](http://localhost:8083/swagger-ui/index.html)
* **Actuator Health (Instance 1):** [http://localhost:8081/actuator/health](http://localhost:8081/actuator/health)
* **H2 Console:** [http://localhost:8081/h2-console](http://localhost:8081/h2-console), [http://localhost:8082/h2-console](http://localhost:8082/h2-console), [http://localhost:8083/h2-console](http://localhost:8083/h2-console) (Credentials: `admin` / `admin`)

---

## 5. Postman Collection & Evaluation Scenarios

Import the file [`aisafe-aircraft-maintenance.postman_collection.json`](aisafe-aircraft-maintenance.postman_collection.json) into Postman:

1. **Auth Login:** Logs in as `atcc` (password `atcc123`) and automatically saves the JWT token into the collection environment variable.
2. **Local Data Retrieval:** Executes `GET http://localhost:8081/api/aircrafts/CS-TKA`. Data is found locally on Instance 1 and returned with `200 OK`.
3. **Multi-Peer Forwarding (Demonstration for evaluation):**
   * Register a new aircraft `CS-PTB` on **Instance 2** (`POST http://localhost:8082/api/aircrafts`).
   * Query `CS-PTB` through **Instance 1** (`GET http://localhost:8081/api/aircrafts/CS-PTB`) $\rightarrow$ Instance 1 forwards unicast to Instance 2 $\rightarrow$ returns `200 OK`.
   * Register a new aircraft `CS-PTC` on **Instance 3** (`POST http://localhost:8083/api/aircrafts`).
   * Query `CS-PTC` through **Instance 1** (`GET http://localhost:8081/api/aircrafts/CS-PTC`) $\rightarrow$ Instance 1 misses, checks Instance 2 (misses), queries Instance 3 $\rightarrow$ returns `200 OK`.
4. **Resilience & Fault Tolerance:**
   * Query non-existent aircraft `CS-ZZZ` on Instance 1 $\rightarrow$ queries all configured peers $\rightarrow$ none has it $\rightarrow$ returns clean `404 Not Found` without circular storms.
   * Stop an instance, query from another $\rightarrow$ timeout is caught and logged, remaining peers are queried, returning `404 Not Found` gracefully without crashing.


---

## 5. Assignment 3 - what this service has

| Requirement | Where |
|---|---|
| Event Sourcing of the aircraft (event store shared by the replicas, snapshot every 10 events, expected version, principal, upcasting) | `aircrafts/eventsourcing/`, ADR-001, ADR-003 |
| Temporal query and audit trail | `GET /api/v3/aircraft/{id}/state?at=...`, `GET /api/v3/aircraft/{id}/events` |
| CQRS read model fed by the event stream, rebuild by replay | `FleetEventStreamProjection`, `POST /api/v3/admin/projections/fleet/rebuild`, ADR-004 |
| SFO Saga step T3 (turnaround 35 min, maintenance check, compensation, idempotency, countermeasures) | `saga/`, ADR-002 |
| Rule R2 data (minimum runway length of the model) | `AircraftModel.minimumRunwayLengthMeters`, gRPC catalog |
| JSON logs with traceId and sagaId, Prometheus metrics, saga metrics, readiness with DB and RabbitMQ | `logback-spring.xml`, `SagaT3Metrics`, `/actuator/prometheus` |
| Resilience4j (retry with backoff and jitter, circuit breaker, bulkhead, timeout, fallback) | `shared/infrastructure/resilience/`, ADR-005 |
| OAuth2 resource server (Keycloak), roles ADMIN / FLIGHT_PLANNER / MAINTENANCE_ENGINEER / AUDITOR, client credentials | `security/infrastructure/`, ADR-006 |
| mTLS and RabbitMQ TLS, private CA of the group | profile `tls`, `scripts/pki/` |
| gRPC internal interaction with Protocol Buffers contract test | `src/main/proto/aircraft_catalog.proto`, ADR-007 |
| Pact message contract of the T3 replies | `src/test/resources/pacts/`, `T3MessagePactProviderTest` |
| Docker image, Kubernetes (3 replicas, HPA 2-6, probes, limits, ConfigMap, Secrets), CI/CD | `Dockerfile`, `k8s/`, `.github/workflows/aircraft-maintenance.yml`, ADR-008 |
| OpenAPI 3 and service catalogue | `src/main/resources/openapi.yaml`, `catalog-info.yaml` |

Design documents: `design/ASSIGNMENT3_*.md` and `design/adr/`.

## 6. Running locally (IntelliJ or terminal)

No secret is in Git, so set these environment variables in the run configuration (any values; the
JWT secrets must be base64 with 32+ bytes, e.g. `openssl rand -base64 32`):

```
JWT_SECRET=<base64>   P2P_JWT_SECRET=<base64>   RABBITMQ_USERNAME=guest   RABBITMQ_PASSWORD=guest
```

1. `docker compose -f docker-compose-rabbitmq.yml up -d` (RabbitMQ, management on http://localhost:15672)
2. Start the 3 instances:
   * Assignment 2 behaviour (database per instance): profiles `jpa,instance1` / `jpa,instance2` / `jpa,instance3`
   * Assignment 3 (event store and saga state shared by the replicas): `jpa,instance1,shared-db` (and 2, 3)
   * add `plain-logs` for readable logs instead of JSON
3. Postman: `aisafe-aircraft-maintenance.postman_collection.json` has the folders A1/A2 (local, profiles
   `jpa,instanceN`) and A3 (folders 1-10). Environments: `aisafe-local.postman_environment.json` for the local run and
   `aisafe-kubernetes.postman_environment.json` for the cluster (fill the passwords from `pki-out/secrets.env`).
   In the cluster only the A3 folders apply: the A1/A2 folders expect 3 separate instances and open endpoints.
   `assignment3-aircraft-maintenance.postman_collection.json` is the A3 subset that the CI pipeline runs with Newman;
   it publishes the T3 messages through the RabbitMQ management API, so it does not need the orchestrator.

Ports: API 8081-8083, gRPC 9091-9093. Legacy users (local only): admin, atcc, operator, technician, supervisor,
planner, engineer, auditor (password `<user>123`). With `OAUTH2_ENABLED=true` the tokens come from Keycloak instead.

## 7. Kubernetes

See the root `README.md` (section Assignment 3 deployment) or run `./scripts/k8s/deploy.sh` on minikube.
