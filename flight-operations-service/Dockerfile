# Flight Operations (SFO Saga orchestrator) - multi-stage build, non-root user. Build from the repository root:
#   docker build -f flight-operations-service/Dockerfile -t aisafe/flight-operations:assignment3 .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY shared-core shared-core
COPY flight-operations-service flight-operations-service
COPY aircraft-maintenance-service/pom.xml aircraft-maintenance-service/pom.xml
COPY airports-routes-service/pom.xml airports-routes-service/pom.xml
RUN chmod +x mvnw && ./mvnw -B -q -pl flight-operations-service -am -DskipTests package
# OpenTelemetry Java agent: traces of HTTP and AMQP to the collector (WP2)
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.10.0/opentelemetry-javaagent.jar /workspace/opentelemetry-javaagent.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system --gid 10001 aisafe && useradd --system --uid 10001 --gid 10001 --home /nonexistent aisafe
COPY --from=build --chown=10001:10001 /workspace/flight-operations-service/target/flight-operations-service-*.jar /app/app.jar
COPY --from=build --chown=10001:10001 /workspace/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
USER 10001
EXPOSE 8071
ENTRYPOINT ["sh", "-c", "exec java -XX:MaxRAMPercentage=75 $JAVA_OPTS -jar /app/app.jar"]
