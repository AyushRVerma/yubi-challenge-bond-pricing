# Multi-stage deterministic build with strictly pinned base images
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder

WORKDIR /build

# 1. Resolve and cache pinned dependencies first
COPY pom.xml .
RUN mvn dependency:go-offline -B

# 2. Copy source, invariant/integration tests, and sample data; run full test suite & package executable JAR
COPY src/ ./src/
COPY tests/ ./tests/
COPY data/ ./data/
RUN mvn clean package -B

# Lightweight runtime stage
FROM eclipse-temurin:21.0.5_11-jre-alpine AS runtime

WORKDIR /app

COPY --from=builder /build/target/bond-pricing-engine.jar /app/bond-pricing-engine.jar
COPY --from=builder /build/data /app/data

RUN mkdir -p /app/output

EXPOSE 8080

ENTRYPOINT ["java", "-XX:+UseG1GC", "-Xms256m", "-Xmx1024m", "-jar", "/app/bond-pricing-engine.jar"]
CMD ["--input", "/app/data/sample-evaluation.json", "--benchmark-count", "5000", "--threads", "4"]
