#!/usr/bin/env bash
# A3 WP5 - deploys the Aircraft & Maintenance service and the infrastructure on a local cluster (minikube).
#
#   minikube start --cpus=4 --memory=8g && minikube addons enable metrics-server
#   ./scripts/k8s/deploy.sh
#
# Steps: namespace -> private CA + TLS secrets -> other secrets -> infrastructure (PostgreSQL, RabbitMQ,
# Keycloak, OTel collector, Jaeger, Prometheus, Grafana, Loki, Fluent Bit) -> image -> service.
set -euo pipefail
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
kubectl apply -f k8s/infra/postgres-aircraft.yaml -f k8s/infra/rabbitmq.yaml -f k8s/infra/keycloak/keycloak.yaml
kubectl apply -f k8s/infra/observability/
kubectl -n "$NS" rollout status statefulset/postgres-aircraft --timeout=180s
kubectl -n "$NS" rollout status deployment/rabbitmq --timeout=240s
kubectl -n "$NS" rollout status deployment/keycloak --timeout=300s

# image built inside minikube, so no registry is needed (in CI the image comes from GHCR)
if command -v minikube >/dev/null && minikube status >/dev/null 2>&1; then
  eval "$(minikube docker-env --shell bash)"
fi
docker build -f aircraft-maintenance-service/Dockerfile -t aisafe/aircraft-maintenance:assignment3 .

kubectl apply -k k8s/aircraft-maintenance
kubectl -n "$NS" rollout status deployment/aircraft-maintenance --timeout=300s
kubectl -n "$NS" get pods -o wide

cat <<INFO

Deployed. Open the tools with port-forward:
  kubectl -n $NS port-forward svc/aircraft-maintenance 8081:8081
  kubectl -n $NS port-forward svc/keycloak 8180:8080
  kubectl -n $NS port-forward svc/grafana 3000:3000        (admin / GRAFANA_PASSWORD in pki-out/secrets.env)
  kubectl -n $NS port-forward svc/jaeger 16686:16686
  kubectl -n $NS port-forward svc/prometheus 9090:9090
  kubectl -n $NS port-forward svc/rabbitmq 15672:15672
INFO
