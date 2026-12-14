# syntax=docker/dockerfile:1

# ---- build ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
# Retry: a dropped connection to Maven Central should not fail the whole image build.
RUN --mount=type=cache,target=/root/.m2 \
    for attempt in 1 2 3; do \
      mvn -B -q dependency:go-offline && exit 0; \
      echo "dependency download failed (attempt $attempt), retrying"; sleep 10; \
    done; exit 1
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
    && cp target/algologs-server-*.jar /build/app.jar

# ---- runtime ----
# Full JDK (not a JRE): user code is compiled with javac and run in a child JVM.
FROM eclipse-temurin:21-jdk
RUN groupadd --system algologs \
    && useradd --system --gid algologs --create-home --home-dir /home/algologs algologs
WORKDIR /app
COPY --from=build --chown=algologs:algologs /build/app.jar app.jar
USER algologs
ENV JAVA_OPTS=""
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
