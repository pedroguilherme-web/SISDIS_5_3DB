#!/usr/bin/env bash
# Regenerates the Java message classes of aircraft_catalog.proto (protoc 25.x, same major as protobuf-java 3.25).
#   PROTOC=/path/to/protoc ./scripts/grpc/generate.sh
# The service stubs (AircraftCatalogGrpc.java) are kept by hand; see the comment in that file.
set -euo pipefail
PROTOC="${PROTOC:-protoc}"
cd "$(dirname "$0")/../../aircraft-maintenance-service"
"$PROTOC" --proto_path=src/main/proto --java_out=src/main/java src/main/proto/aircraft_catalog.proto
echo "Generated into aircraft-maintenance-service/src/main/java/aisafe/grpc/aircraft/v1"
