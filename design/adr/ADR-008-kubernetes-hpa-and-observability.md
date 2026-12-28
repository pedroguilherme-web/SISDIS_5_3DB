# ADR-008: Kubernetes deployment, HPA and the observability stack

- **Status:** Accepted
- **Date:** 2026-12-28
- **Author:** Martim Alves (1240690)
- **Component:** `aircraft-maintenance-service`

## Context
A3 WP5 requires Docker images (multi-stage, non-root), Kubernetes with at least two replicas, ConfigMaps, Secrets, probes and
limits, the infrastructure as manifests, and (group of 4) an HPA with load-test evidence. WP2 requires logs, metrics and traces.

## Decision
* Plain manifests (+ kustomization) in `k8s/`, single-node minikube/kind; infrastructure single instance.
* Aircraft & Maintenance: Deployment of 3 replicas (HPA 2-6 at 60 % CPU), all replicas share the service's PostgreSQL
  (event store, saga state, read model), shared projection queue, instance id = pod name.
* Probes and Prometheus on a separate management port (9090) so they work with mTLS on the API port.
* Traces with the OpenTelemetry Java agent in the image (exports OTLP to the collector -> Jaeger); Micrometer tracing off in
  Kubernetes to avoid duplicate spans. Logs: Fluent Bit -> Loki. Metrics: Prometheus + Grafana, alert rules in a ConfigMap.

## Alternatives considered
1. **Helm charts**: more flexible, but more to learn and explain; kustomize is built into kubectl.
2. **Micrometer OTLP exporter in the app**: the exporter is not part of this Maven build; the agent also covers JDBC/AMQP.
3. **StatefulSet for the service** (stable names for the outbox partition): the outbox now takes over orphan rows after 30 s,
   so a Deployment (needed for simple HPA scaling) is enough.

## Consequences
* One script (`scripts/k8s/deploy.sh`) deploys everything from scratch; CI does the same on kind.
* Infrastructure is not highly available (accepted for a student laptop, documented as a limitation).
