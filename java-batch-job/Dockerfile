FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean test package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /app/target/loan-batch-job-1.0.0.jar app.jar
COPY sample-data/loans_eod.dat /data/input/loans_eod.dat
ENV BATCH_INPUT_FILE=/data/input/loans_eod.dat
ENV BATCH_OUTPUT_FILE=/data/output/loans_eod_out.txt
ENTRYPOINT ["java", "-jar", "app.jar"]
