# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace

COPY pom.xml .
COPY sutra-contracts/pom.xml sutra-contracts/pom.xml
COPY sutra-core/pom.xml sutra-core/pom.xml
COPY sutra-api/pom.xml sutra-api/pom.xml
COPY sutra-worker/pom.xml sutra-worker/pom.xml
RUN mvn -B -DskipTests dependency:go-offline

COPY sutra-contracts/src sutra-contracts/src
COPY sutra-core/src sutra-core/src
COPY sutra-api/src sutra-api/src
COPY sutra-worker/src sutra-worker/src
RUN mvn -B -DskipTests package \
    && cp sutra-api/target/sutra-api-0.0.1-SNAPSHOT.jar /workspace/sutra-api.jar \
    && cp sutra-worker/target/sutra-worker-0.0.1-SNAPSHOT.jar /workspace/sutra-worker.jar

FROM eclipse-temurin:21-jre-alpine AS api
WORKDIR /app
RUN addgroup -S sutra && adduser -S sutra -G sutra
COPY --from=builder /workspace/sutra-api.jar /app/app.jar
USER sutra
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM eclipse-temurin:21-jre-alpine AS worker
WORKDIR /app
RUN addgroup -S sutra && adduser -S sutra -G sutra
COPY --from=builder /workspace/sutra-worker.jar /app/app.jar
USER sutra
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
