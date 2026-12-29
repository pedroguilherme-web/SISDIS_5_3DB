#!/usr/bin/env bash
# A3 WP5 - deploys the Aircraft & Maintenance service and the infrastructure on a local cluster (minikube).
#
#   minikube start --cpus=4 --memory=8g && minikube addons enable metrics-server
#   ./scripts/k8s/deploy.sh
#
# Steps: namespace -> private CA + TLS secrets -> other secrets -> infrastructure (PostgreSQL, RabbitMQ,
# Keycloak, OTel collector, Jaeger, Prometheus, Grafana, Loki, Fluent Bit) -> image -> service.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep "/CN=..." arguments of openssl as they are
cd "$(dirname "$0")/../.."
NS=aisafe
export PKI_PASSWORD="${PKI_PASSWORD:-$(openssl rand -hex 12)}"

kubectl apply -f k8s/namespace.yaml

# certificates of the group CA (mTLS and RabbitMQ TLS)
[ -f pki-out/ca.crt ] || ./scripts/pki/create-pki.sh pki-out
./scripts/pki/create-k8s-secrets.sh pki-out "$NS"
./scripts/k8s/create-secrets.sh "$NS"

# infrastructure
kubectl -n "$NS" create configmap keycloak-realm --from-file=k8s/infra/keycloak/realm-aisafe.json \
  --dry-run=client -o yaml | kubectl apply -f -
kubectl -n "$NS" create configmap grafana-dashboards \
  --from-file=k8s/infra/observability/grafana-dashboard-aircraft.json --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -f k8s/infra/postgres-aircraft.yaml -f k8s/infra/postgres-airports.yaml -f k8s/infra/postgres-flights.yaml \
  -f k8s/infra/rabbitmq.yaml -f k8s/infra/keycloak/keycloak.yaml
# only the manifests: the dashboard JSON in this folder goes in through the configmap above
for f in k8s/infra/observability/*.yaml; do kubectl apply -f "$f"; done
kubectl -n "$NS" rollout status statefulset/postgres-aircraft --timeout=180s
kubectl -n "$NS" rollout status deployment/rabbitmq --timeout=240s
kubectl -n "$NS" rollout status deployment/keycloak --timeout=300s

# image built inside minikube, so no registry is needed (in CI the image comes from GHCR)
if command -v minikube >/dev/null && minikube status >/dev/null 2>&1; then
  eval "$(minikube docker-env --shell bash)"
fi
docker build -f aircraft-maintenance-service/Dockerfile -t aisafe/aircraft-maintenance:assignment3 .
docker build -f airports-routes-service/Dockerfile -t aisafe/airports-routes:assignment3 .
docker build -f flight-operations-service/Dockerfile -t aisafe/flight-operations:assignment3 .

# the three services: Aircraft & Maintenance, Airports & Routes (manifests of that service + config of this cluster)
# and Flight Operations (SFO Saga orchestrator)
kubectl apply -k k8s/aircraft-maintenance
kubectl apply -f k8s/airports-routes/configmap.yaml
kubectl -n "$NS" apply -f airports-routes-service/k8s/deployment.yaml -f airports-routes-service/k8s/service.yaml
kubectl apply -f k8s/flight-operations/flight-operations.yaml
kubectl -n "$NS" rollout status deployment/aircraft-maintenance --timeout=300s
kubectl -n "$NS" rollout status deployment/airports-routes --timeout=300s
kubectl -n "$NS" rollout status deployment/flight-operations --timeout=300s
kubectl -n "$NS" get pods -o wide

cat <<INFO

Deployed. Open the tools with port-forward:
  kubectl -n $NS port-forward svc/aircraft-maintenance 8081:8081 9090:9090
  kubectl -n $NS port-forward svc/airports-routes 8092:8092
  kubectl -n $NS port-forward svc/flight-operations 8071:8071
  kubectl -n $NS port-forward svc/keycloak 8180:8080
  kubectl -n $NS port-forward svc/grafana 3000:3000        (admin / GRAFANA_PASSWORD in pki-out/secrets.env)
  kubectl -n $NS port-forward svc/jaeger 16686:16686
  kubectl -n $NS port-forward svc/prometheus 9090:9090
  kubectl -n $NS port-forward svc/rabbitmq 15672:15672
INFO
