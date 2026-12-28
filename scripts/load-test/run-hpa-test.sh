#!/usr/bin/env bash
# Evidence of elasticity (A3, group of 4): runs the k6 load test and records the HPA and the pods every 15 s.
#   ./scripts/load-test/run-hpa-test.sh      (needs: port-forward of the service on 8081 and of Keycloak on 8180)
set -euo pipefail
NS=aisafe
OUT=load-test-results
mkdir -p "$OUT"
TOKEN=$(./scripts/load-test/token.sh planner1)
( while true; do
    date -u +"%Y-%m-%dT%H:%M:%SZ" >> "$OUT/hpa.log"
    kubectl -n "$NS" get hpa aircraft-maintenance --no-headers >> "$OUT/hpa.log"
    kubectl -n "$NS" get pods -l app=aircraft-maintenance --no-headers >> "$OUT/hpa.log"
    sleep 15
  done ) &
WATCHER=$!
trap 'kill $WATCHER' EXIT
TOKEN="$TOKEN" k6 run --summary-export "$OUT/k6-summary.json" scripts/load-test/aircraft-fleet.js | tee "$OUT/k6.txt"
echo "Results in $OUT/ (hpa.log shows the replicas going from 2 up and back down)"
