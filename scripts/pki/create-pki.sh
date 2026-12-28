#!/usr/bin/env bash
# A3 WP4 - Private certificate authority of group 5 and the certificates for mTLS.
#
#   ./scripts/pki/create-pki.sh [output-dir]      (default: ./pki-out, ignored by Git)
#
# Creates:
#   ca.key / ca.crt                  private CA "AISafe G05 Root CA" (10 years)
#   <name>.key / <name>.crt          certificate signed by the CA (1 year), serverAuth + clientAuth
#   <name>-keystore.p12              key + certificate chain, for Spring Boot (alias "aisafe")
#   truststore.p12                   only the CA certificate: a peer is trusted if the CA signed it
# for: aircraft-maintenance-service, airports-routes-service, flight-operations-service, rabbitmq.
#
# Nothing of this goes to Git. In Kubernetes the files become Secrets:
#   ./scripts/pki/create-k8s-secrets.sh <output-dir> <namespace>
set -euo pipefail

OUT="${1:-./pki-out}"
PASS="${PKI_PASSWORD:?set PKI_PASSWORD (password of the keystores and truststore)}"
DAYS_CA=3650
DAYS_CERT=365
NAMESPACE="${NAMESPACE:-aisafe}"
mkdir -p "$OUT"
cd "$OUT"

if [ ! -f ca.key ]; then
  openssl req -x509 -newkey rsa:4096 -sha256 -nodes -days "$DAYS_CA" \
    -subj "/C=PT/O=ISEP SISDIS G05/CN=AISafe G05 Root CA" \
    -keyout ca.key -out ca.crt \
    -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign"
  echo "CA created: $OUT/ca.crt"
fi

issue() {
  local name="$1"
  cat > "$name.ext" <<EXT
basicConstraints=CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth,clientAuth
subjectAltName=DNS:$name,DNS:$name.$NAMESPACE,DNS:$name.$NAMESPACE.svc,DNS:$name.$NAMESPACE.svc.cluster.local,DNS:localhost,IP:127.0.0.1
EXT
  openssl req -newkey rsa:2048 -sha256 -nodes -subj "/C=PT/O=ISEP SISDIS G05/CN=$name" \
    -keyout "$name.key" -out "$name.csr"
  openssl x509 -req -sha256 -days "$DAYS_CERT" -in "$name.csr" -CA ca.crt -CAkey ca.key \
    -CAcreateserial -extfile "$name.ext" -out "$name.crt"
  openssl pkcs12 -export -name aisafe -inkey "$name.key" -in "$name.crt" -certfile ca.crt \
    -passout "pass:$PASS" -out "$name-keystore.p12"
  rm -f "$name.csr" "$name.ext"
  echo "Certificate issued: $name"
}

for svc in aircraft-maintenance-service airports-routes-service flight-operations-service rabbitmq; do
  issue "$svc"
done

rm -f truststore.p12
keytool -importcert -noprompt -alias aisafe-ca -file ca.crt -storetype PKCS12 \
  -keystore truststore.p12 -storepass "$PASS"
echo "Truststore created: $OUT/truststore.p12"
