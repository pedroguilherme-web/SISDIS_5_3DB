# Assignment 3 - WP5 Deployment, CI/CD and governance (Aircraft & Maintenance)

## 1. Containers and Kubernetes (deployment view)

```mermaid
flowchart LR
  subgraph ns[namespace aisafe]
    subgraph am[Deployment aircraft-maintenance - 3 replicas, HPA 2..6]
      p1[pod] --- p2[pod] --- p3[pod]
    end
    svc[Service aircraft-maintenance\n8081 http, 9091 grpc, 9090 mgmt] --> am
    am --> pg[(StatefulSet postgres-aircraft)]
    am --> mq[[RabbitMQ 5671 TLS]]
    am --> kc[Keycloak]
    am --> otel[OTel collector] --> jg[Jaeger]
    prom[Prometheus + alerts] --> am
    fb[Fluent Bit] --> loki[Loki]
    graf[Grafana] --> prom & loki & jg
  end
```

* Image: `aircraft-maintenance-service/Dockerfile` - multi-stage (JDK build, JRE runtime), user 10001, OpenTelemetry agent.
* `k8s/aircraft-maintenance/`: Deployment (3 replicas, rolling update with `maxUnavailable: 0`, startup/liveness/readiness
  probes on the management port, requests 250m/512Mi, limits 1 CPU/1Gi, read-only root filesystem), Service, ConfigMap,
  HPA (2-6 pods, 60 % CPU), PodDisruptionBudget. Secret example only (`secret.example.yaml`).
* `k8s/infra/`: PostgreSQL of this service, RabbitMQ (TLS), Keycloak (realm import), OTel collector, Jaeger all-in-one,
  Prometheus (+ alert rules), Grafana (+ dashboard), Loki + Fluent Bit. Single instance each (allowed for infrastructure).
* From scratch on minikube: `minikube start --cpus=4 --memory=8g && minikube addons enable metrics-server`, then
  `./scripts/k8s/deploy.sh` (creates CA, Secrets, infra, image and the service).

## 2. CI/CD (`.github/workflows/aircraft-maintenance.yml`)
1. **build-test**: `mvnw -pl aircraft-maintenance-service -am verify` - unit tests, Pact (T3 messages), gRPC proto contract test.
2. **postman**: RabbitMQ service container, 3 replicas with `shared-db`, Newman runs the A3 collection.
3. **image**: build and push to GHCR (`:<sha>` and `:assignment3`).
4. **deploy**: kind cluster, infra + service with the new image tag, rollout status, smoke test (probes up, API without token refused),
   `kubectl rollout undo` if a step fails.

## 3. API contracts and evolution
* OpenAPI 3: `src/main/resources/openapi.yaml` (generated from the running service, also live at `/v3/api-docs`).
* gRPC: `src/main/proto/aircraft_catalog.proto`, contract `src/test/resources/contracts/aircraft-catalog-grpc-v1.json`
  (field numbers/types and interactions, `AircraftCatalogContractTest`).
* Messages: Pact `src/test/resources/pacts/sfo-orchestrator-aircraft-maintenance-t3.json` (T3 replies, `T3MessagePactProviderTest`).
  The mandatory D1 contract (T2 replies) and the HTTP pair Flight Operations -> Airports & Routes are in airports-routes-service.
* Versions of this service: v1 (A1 commands), v2 (A2 CQRS fleet), v3 (A3 event sourcing). The A1 breaking change and the
  `Deprecation`/`Sunset` headers of v2 apply to the Flight Operations API (variant A1); this service adds v3 endpoints without
  breaking v1/v2, so none of its versions is deprecated.

## 4. SLIs and SLOs

| SLI (Prometheus) | SLO | Measured with |
|---|---|---|
| Availability: 1 - 5xx / all requests (`http_server_requests_seconds_count`) | >= 99.5 % per 30 days | Grafana panel "Error rate" |
| Latency of reads `/api/v2/fleet/**`, `/api/v3/aircraft/**` (p95) | < 300 ms; p99 < 500 ms | panel "Latency", alert HighP95Latency |
| T3 handling time p95 (`aisafe_saga_step_duration_seconds`) | < 200 ms | panel "T3 duration" |
| DLQ depth (`aisafe_queue_depth{queue=~".*dlq"}`) | 0 for more than 5 min | alert DeadLetterQueueNotEmpty |

Load test: `scripts/load-test/aircraft-fleet.js` (k6: ramp to 60 virtual users, thresholds p95 < 500 ms and < 1 % errors);
`scripts/load-test/run-hpa-test.sh` records the HPA and the pods every 15 s during the test (evidence of elasticity:
replicas grow from 2 and come back after the cool-down of 120 s).
