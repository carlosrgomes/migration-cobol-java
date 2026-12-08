# java-batch-job

## Overview

Aplicação batch stateless em **Java 21 + Spring Boot 3.4.3** (`spring.main.web-application-type=none`) projetada para execução como **Google Cloud Run Job**, migrada a partir do job noturno COBOL **EOD** `mainframe/cobol/LOANBAT.cbl` (`mainframe/jcl/LOANBAT.jcl`). Lê arquivos posicionais de 80 bytes (mesmo formato do `GO.SYSIN` do MVS 3.8j), aplica as regras de crédito em ponto fixo (`BigDecimal` + `RoundingMode.HALF_UP`), gera o arquivo de saída detalhado (`LOANRES|`) com totalizadores (`BATCHSUM|`) e encerra com código de saída `0`.

## Interface

- [`src/main/java/com/modernization/batch/LoanBatchJobApplication.java`](./src/main/java/com/modernization/batch/LoanBatchJobApplication.java): Entrypoint `CommandLineRunner` que lê `BATCH_INPUT_FILE`, `BATCH_OUTPUT_FILE`, `CLOUD_RUN_TASK_INDEX` e `CLOUD_RUN_TASK_COUNT`, executa o lote e encerra a JVM via `SpringApplication.exit`.
- [`src/main/java/com/modernization/batch/LoanBatchProcessor.java`](./src/main/java/com/modernization/batch/LoanBatchProcessor.java):
  - `processFile(Path inputFile, Path outputFile) -> BatchSummary`
  - `evaluate(String customerId, BigDecimal principal, int termMonths, int creditScore, BigDecimal annualIncome) -> RecordResult`
  - `RecordResult.toLoanResLine() -> String`
  - `BatchSummary.toBatchSumLine() -> String`
- [`sample-data/loans_eod.dat`](./sample-data/loans_eod.dat): Arquivo posicional de 80 bytes com os 7 registros de fechamento EOD idênticos ao `GO.SYSIN` de `LOANBAT.jcl`.
- [`Dockerfile`](./Dockerfile): Build multi-stage Maven + Eclipse Temurin 21 JRE pronto para `gcloud run jobs deploy --source=./java-batch-job`.

## Invariants

- [`LoanBatchProcessor.java:63-90`]: Regras de validação, faixas de risco (`A`/`B`/`C`), escala 6 na taxa mensal (`RoundingMode.HALF_UP`) e totalizadores (`WS-TOT-*`, `WS-SUM-PRINCIPAL`, `WS-SUM-PAYABLE`) devem manter paridade exata com `mainframe/cobol/LOANBAT.cbl`.
- [`application.yml:4-5`]: `spring.main.web-application-type: none` é obrigatório para que o container execute o job até o fim e encerre sem abrir porta HTTP (requisito de Cloud Run Jobs).

## Side Effects

- [`LoanBatchProcessor.java:99-102`]: Cria diretórios pai (se necessário) e grava o arquivo de saída em `BATCH_OUTPUT_FILE` (disco local ou bucket Cloud Storage montado via volume GCS FUSE no Cloud Run Jobs).
- Emite logs estruturados no `stdout` (capturados automaticamente pelo Cloud Logging no Google Cloud).

## Verification

- Run (unitário via Docker): `docker run --rm -v "$(pwd)/java-batch-job:/app" -w /app maven:3.9.9-eclipse-temurin-21 mvn -B clean test`
- Run (paridade ponta a ponta): `docker compose up --abort-on-container-exit --exit-code-from parity-tests`
