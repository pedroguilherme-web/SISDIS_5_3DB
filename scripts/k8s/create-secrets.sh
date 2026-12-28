#!/usr/bin/env bash
# A3 WP4/WP5 - creates every Secret of the deployment with random values (nothing secret is in Git).
# The generated values are written to ./pki-out/secrets.env (ignored by Git) so you can log in to the tools.
#   ./scripts/k8s/create-secrets.sh [namespace]
set -euo pipefail
NS="${1:-aisafe}"
OUT=./pki-out
mkdir -p "$OUT"
ENV_FILE="$OUT/secrets.env"
rand() { openssl rand -hex 16; }

if [ ! -f "$ENV_FILE" ]; then
  cat > "$ENV_FILE" <<VALUES
POSTGRES_AIRCRAFT_PASSWORD=$(rand)
RABBITMQ_USERNAME=aisafe
RABBITMQ_PASSWORD=$(rand)
KEYCLOAK_ADMIN_PASSWORD=$(rand)
AIRCRAFT_CLIENT_SECRET=$(rand)
AIRPORTS_CLIENT_SECRET=$(rand)
FLIGHTS_CLIENT_SECRET=$(rand)
DEMO_ADMIN_PASSWORD=$(rand)
DEMO_PLANNER_PASSWORD=$(rand)
DEMO_ENGINEER_PASSWORD=$(rand)
DEMO_AUDITOR_PASSWORD=$(rand)
GRAFANA_PASSWORD=$(rand)
JWT_SECRET=$(openssl rand -base64 32)
P2P_JWT_SECRET=$(openssl rand -base64 32)
VALUES
  echo "Generated $ENV_FILE"
fi
# shellcheck disable=SC1090
source "$ENV_FILE"

apply() { kubectl -n "$NS" create secret generic "$@" --dry-run=client -o yaml | kubectl apply -f -; }

apply postgres-aircraft-credentials --from-literal=username=aircraft --from-literal=password="$POSTGRES_AIRCRAFT_PASSWORD"
apply rabbitmq-credentials --from-literal=username="$RABBITMQ_USERNAME" --from-literal=password="$RABBITMQ_PASSWORD"
apply grafana-credentials --from-literal=password="$GRAFANA_PASSWORD"
apply keycloak-secrets \
  --from-literal=KC_BOOTSTRAP_ADMIN_USERNAME=admin --from-literal=KC_BOOTSTRAP_ADMIN_PASSWORD="$KEYCLOAK_ADMIN_PASSWORD" \
  --from-literal=AIRCRAFT_CLIENT_SECRET="$AIRCRAFT_CLIENT_SECRET" --from-literal=AIRPORTS_CLIENT_SECRET="$AIRPORTS_CLIENT_SECRET" \
  --from-literal=FLIGHTS_CLIENT_SECRET="$FLIGHTS_CLIENT_SECRET" \
  --from-literal=DEMO_ADMIN_PASSWORD="$DEMO_ADMIN_PASSWORD" --from-literal=DEMO_PLANNER_PASSWORD="$DEMO_PLANNER_PASSWORD" \
  --from-literal=DEMO_ENGINEER_PASSWORD="$DEMO_ENGINEER_PASSWORD" --from-literal=DEMO_AUDITOR_PASSWORD="$DEMO_AUDITOR_PASSWORD"
apply aircraft-maintenance-secrets \
  --from-literal=DATABASE_URL=jdbc:postgresql://postgres-aircraft:5432/aircraft \
  --from-literal=DATABASE_USERNAME=aircraft --from-literal=DATABASE_PASSWORD="$POSTGRES_AIRCRAFT_PASSWORD" \
  --from-literal=RABBITMQ_USERNAME="$RABBITMQ_USERNAME" --from-literal=RABBITMQ_PASSWORD="$RABBITMQ_PASSWORD" \
  --from-literal=OAUTH2_CLIENT_SECRET="$AIRCRAFT_CLIENT_SECRET" \
  --from-literal=JWT_SECRET="$JWT_SECRET" --from-literal=P2P_JWT_SECRET="$P2P_JWT_SECRET"
echo "Secrets created in namespace $NS (values in $ENV_FILE)"
