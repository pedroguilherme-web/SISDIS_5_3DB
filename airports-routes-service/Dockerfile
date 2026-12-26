FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY . .
RUN chmod +x mvnw && ./mvnw -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --home /nonexistent aisafe
COPY --from=build --chown=10001:10001 /workspace/airports-routes-service/target/airports-routes-service-*.jar app.jar
USER 10001
EXPOSE 8092
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
