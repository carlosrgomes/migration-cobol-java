# java-batch-job

## Overview

Stateless **Java 21 + Spring Boot 3.4.3** batch application (`spring.main.web-application-type=none`) built for **Google Cloud Run Jobs**, migrated from the nightly COBOL End-of-Day (EOD) batch job `mainframe/cobol/LOANBAT.cbl` (`mainframe/jcl/LOANBAT.jcl`). Reads 80-byte fixed-width files (matching MVS 3.8j `GO.SYSIN`), applies exact fixed-point credit rules (`BigDecimal` + `RoundingMode.HALF_UP`), writes detailed `LOANRES|` records plus the `BATCHSUM|` reconciliation trailer, and exits with code `0`.

## Interface

- [`src/main/java/com/modernization/batch/LoanBatchJobApplication.java`](./src/main/java/com/modernization/batch/LoanBatchJobApplication.java): `CommandLineRunner` entrypoint reading `BATCH_INPUT_FILE`, `BATCH_OUTPUT_FILE`, `CLOUD_RUN_TASK_INDEX`, and `CLOUD_RUN_TASK_COUNT`, executing the batch, and exiting cleanly via `SpringApplication.exit`.
- [`src/main/java/com/modernization/batch/LoanBatchProcessor.java`](./src/main/java/com/modernization/batch/LoanBatchProcessor.java):
  - `processFile(Path inputFile, Path outputFile) -> BatchSummary`
  - `evaluate(String customerId, BigDecimal principal, int termMonths, int creditScore, BigDecimal annualIncome) -> RecordResult`
  - `RecordResult.toLoanResLine() -> String`
  - `BatchSummary.toBatchSumLine() -> String`
- [`sample-data/loans_eod.dat`](./sample-data/loans_eod.dat): 80-byte fixed-width sample file with the 7 EOD records matching `LOANBAT.jcl`.
- [`Dockerfile`](./Dockerfile): Multi-stage Maven + Eclipse Temurin 21 JRE image ready for `gcloud run jobs deploy --source=./java-batch-job`.

## Invariants

- [`LoanBatchProcessor.java:63-90`]: Validation rules, risk tiers (`A`/`B`/`C`), scale-6 monthly rate (`RoundingMode.HALF_UP`), and EOD accumulators (`WS-TOT-*`, `WS-SUM-PRINCIPAL`, `WS-SUM-PAYABLE`) must maintain exact parity with `mainframe/cobol/LOANBAT.cbl`.
- [`application.yml:4-5`]: `spring.main.web-application-type: none` is required so the container runs to completion and exits without binding an HTTP port (Cloud Run Jobs contract).

## Side Effects

- [`LoanBatchProcessor.java:99-102`]: Creates parent directories if needed and writes the output file to `BATCH_OUTPUT_FILE` (local disk or Cloud Storage bucket mounted via GCS FUSE in Cloud Run Jobs).
- Emits structured summary logs to `stdout` (captured automatically by Cloud Logging on Google Cloud).

## Verification

- Run (unit tests via Docker): `docker run --rm -v "$(pwd)/java-batch-job:/app" -w /app maven:3.9.9-eclipse-temurin-21 mvn -B clean test`
- Run (end-to-end parity): `docker compose build && docker compose run --rm parity-tests && docker compose down`
