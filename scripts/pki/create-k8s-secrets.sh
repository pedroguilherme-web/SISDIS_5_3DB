#!/usr/bin/env bash
# Puts the certificates made by create-pki.sh into Kubernetes Secrets (never into Git).
#   ./scripts/pki/create-k8s-secrets.sh ./pki-out aisafe
set -euo pipefail
OUT="${1:-./pki-out}"
NS="${2:-aisafe}"
PASS="${PKI_PASSWORD:?set PKI_PASSWORD}"

for svc in aircraft-maintenance-service airports-routes-service flight-operations-service; do
  kubectl -n "$NS" create secret generic "$svc-tls" \
    --from-file=keystore.p12="$OUT/$svc-keystore.p12" \
    --from-file=truststore.p12="$OUT/truststore.p12" \
    --from-literal=TLS_KEYSTORE_PASSWORD="$PASS" \
    --from-literal=TLS_TRUSTSTORE_PASSWORD="$PASS" \
    --dry-run=client -o yaml | kubectl apply -f -
done

kubectl -n "$NS" create secret generic rabbitmq-tls \
  --from-file=ca.crt="$OUT/ca.crt" --from-file=tls.crt="$OUT/rabbitmq.crt" --from-file=tls.key="$OUT/rabbitmq.key" \
  --dry-run=client -o yaml | kubectl apply -f -
echo "Secrets created in namespace $NS"
