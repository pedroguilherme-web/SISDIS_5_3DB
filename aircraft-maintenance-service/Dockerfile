# A3 WP5 - image of the Aircraft & Maintenance service (multi-stage build, non-root user).
# Build from the repository root (the service needs the parent pom and shared-core):
#   docker build -f aircraft-maintenance-service/Dockerfile -t aisafe/aircraft-maintenance:assignment3 .

# 1) build: Maven inside a JDK image; only the jar goes to the final image
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY shared-core shared-core
COPY aircraft-maintenance-service aircraft-maintenance-service
COPY airports-routes-service/pom.xml airports-routes-service/pom.xml
COPY flight-operations-service/pom.xml flight-operations-service/pom.xml
RUN chmod +x mvnw && ./mvnw -B -q -pl aircraft-maintenance-service -am -DskipTests package
# OpenTelemetry Java agent: exports the traces (HTTP, AMQP, JDBC) to the OTel collector -> Jaeger
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.10.0/opentelemetry-javaagent.jar /workspace/opentelemetry-javaagent.jar

# 2) runtime: JRE only, user 10001 (no root)
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system --gid 10001 aisafe && useradd --system --uid 10001 --gid 10001 --home /nonexistent aisafe
COPY --from=build --chown=10001:10001 /workspace/aircraft-maintenance-service/target/aircraft-maintenance-service-*.jar /app/app.jar
COPY --from=build --chown=10001:10001 /workspace/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
USER 10001
# 8081 API (HTTP or HTTPS with the tls profile), 9091 gRPC, 9090 probes and Prometheus
EXPOSE 8081 9091 9090
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
