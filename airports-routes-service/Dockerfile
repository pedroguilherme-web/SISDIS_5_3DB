FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY . .
RUN chmod +x mvnw && ./mvnw -B -DskipTests package
# OpenTelemetry Java agent: traces of HTTP and AMQP to the collector (WP2)
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.10.0/opentelemetry-javaagent.jar /workspace/opentelemetry-javaagent.jar

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --home /nonexistent aisafe
COPY --from=build --chown=10001:10001 /workspace/airports-routes-service/target/airports-routes-service-*.jar app.jar
COPY --from=build --chown=10001:10001 /workspace/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
USER 10001
EXPOSE 8092
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
