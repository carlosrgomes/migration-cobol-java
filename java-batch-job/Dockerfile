FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean test package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN addgroup --system appgroup && adduser --system --ingroup appgroup appuser \
    && mkdir -p /data/input /data/output \
    && chown -R appuser:appgroup /data /app
COPY --from=build --chown=appuser:appgroup /app/target/loan-batch-job-1.0.0.jar app.jar
COPY --chown=appuser:appgroup sample-data/loans_eod.dat /data/input/loans_eod.dat
ENV BATCH_INPUT_FILE=/data/input/loans_eod.dat
ENV BATCH_OUTPUT_FILE=/data/output/loans_eod_out.txt
USER appuser
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
    CMD test -f /app/app.jar || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
