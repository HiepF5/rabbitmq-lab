# syntax=docker/dockerfile:1
# Build context = thư mục gốc rabbitmq-lab (multi-module):
#   docker build -f producer-service/Dockerfile -t rabbitmq-lab/producer-service .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY producer-service/pom.xml producer-service/
COPY consumer-service/pom.xml consumer-service/
# Cache dependency layer
RUN mvn -q -B -pl producer-service -am dependency:go-offline
COPY producer-service/src producer-service/src
RUN mvn -q -B -pl producer-service -am package -DskipTests

FROM eclipse-temurin:21-jre
# Chạy bằng user không phải root (Zero Trust / least privilege)
# curl phục vụ healthcheck của docker compose
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --home /app app
WORKDIR /app
COPY --from=build /workspace/producer-service/target/producer-service.jar app.jar
USER app
EXPOSE 8081
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
