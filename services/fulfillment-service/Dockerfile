# syntax=docker/dockerfile:1
# Multi-stage build (ADR-0014): build, extract Spring Boot layers, run on a JRE-only image.
# Build context is this service folder: docker build -t fulfillment-service .

FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml lombok.config ./
RUN ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q -DskipTests -Djacoco.skip=true package \
 && java -Djarmode=tools -jar target/fulfillment-service-*.jar extract --layers --destination target/extracted

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
# Least-changing layers first, so a code change rebuilds only the last layer.
COPY --from=build /workspace/target/extracted/dependencies/ ./
COPY --from=build /workspace/target/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/target/extracted/application/ ./
USER app
EXPOSE 8086
# JVM flags for small containers (ADR-0014); override with JAVA_OPTS.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/fulfillment-service-*.jar"]
