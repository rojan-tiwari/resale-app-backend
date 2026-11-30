# syntax=docker/dockerfile:1

# ---- build the jar ------------------------------------------------------------------------------------------------------------
# The Maven wrapper pins the Maven version. Dependencies are downloaded in their own layer, so changing source code does not download them again.
# Tests are not run here: the pipeline runs them (`./mvnw verify`) before an image is built.
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q -DskipTests package && mv target/resale-market-api-*.jar /build/app.jar

# ---- run it ------------------------------------------------------------------------------------------------------------------
# A JRE only, and an ordinary user: the process cannot write anywhere but the upload folder and /tmp.
FROM eclipse-temurin:21-jre-alpine AS runtime
RUN addgroup -g 10001 -S resale && adduser -u 10001 -S -G resale -H -s /sbin/nologin resale \
    && mkdir -p /data/uploads && chown -R resale:resale /data
WORKDIR /app
COPY --from=build --chown=resale:resale /build/app.jar app.jar
USER resale:resale
ENV STORAGE_ROOT=/data/uploads \
    SERVER_PORT=8080 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/urandom"
VOLUME /data/uploads
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=8 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health/readiness || exit 1
# `exec` form: the JVM is process 1 and receives SIGTERM, which starts the graceful shutdown (server.shutdown=graceful).
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
