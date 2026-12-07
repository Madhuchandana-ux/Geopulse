# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY services/api/mvnw services/api/pom.xml ./
COPY services/api/.mvn .mvn
RUN chmod +x mvnw

COPY services/api/src src
RUN ./mvnw -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S geopulse && adduser -S geopulse -G geopulse

COPY --from=builder /workspace/target/*.jar /app/app.jar
RUN chown -R geopulse:geopulse /app

USER geopulse:geopulse

EXPOSE 8080

ENV JAVA_OPTS="-XX:MaxRAMPercentage=50.0 -Djava.security.egd=file:/dev/./urandom"

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT:-8080}/actuator/health >/dev/null 2>&1 || exit 1

ENTRYPOINT ["sh", "-c", "if [ -z \"${PORT:-}\" ]; then unset PORT; fi; exec java $JAVA_OPTS -jar /app/app.jar"]
