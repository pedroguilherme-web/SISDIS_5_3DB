#!/usr/bin/env bash
# Gets an access token from Keycloak for a demo user (password from pki-out/secrets.env).
#   ./scripts/load-test/token.sh planner1
set -euo pipefail
USER="${1:-planner1}"
source ./pki-out/secrets.env
case "$USER" in
  admin1) PASS=$DEMO_ADMIN_PASSWORD ;; planner1) PASS=$DEMO_PLANNER_PASSWORD ;;
  engineer1) PASS=$DEMO_ENGINEER_PASSWORD ;; auditor1) PASS=$DEMO_AUDITOR_PASSWORD ;;
esac
curl -s -d grant_type=password -d client_id=aisafe-postman -d username="$USER" -d password="$PASS" \
  "${KEYCLOAK_URL:-http://localhost:8180}/realms/aisafe/protocol/openid-connect/token" | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])'
