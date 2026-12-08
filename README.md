# Agentic COBOL (Mainframe MVS 3.8j) to Java 21 Modernization (Cloud Run API + Cloud Run Jobs) — Blueprint

> 🌐 **Language:** **English** (default) | [Português (BR)](./README-pt.md)  
> 📝 **Full Blog Articles:** [English (`Artigo-eng.md`)](./Artigo-eng.md) | [Português (`Artigo.md`)](./Artigo.md)  
> 👤 **Author:** Carlos Barbero — Google Developer Expert & Google Cloud Ambassador (App Modernization)

A complete, runnable modernization lab demonstrating how to migrate legacy **IBM OS/VS COBOL (ANSI-74)** banking workloads running on a **real IBM S/370 Mainframe emulator (Hercules + MVS 3.8j TK5)** to:
1. **A Java 21 + Spring Boot 3 REST API** (`java-api/`), generated with **Prompt + Antigravity Swarm** and ready for **Google Cloud Run Services**.
2. **A Java 21 Nightly End-of-Day Batch Job** (`java-batch-job/`), migrated from JCL `LOANBAT` to **Google Cloud Run Jobs**.

Everything runs locally with **Docker Compose** and is verified by an **automated cent-for-cent parity test suite (`10/10` passing)** against the real `IKFCBL00` COBOL compiler on MVS 3.8j.

---

## 1. Why Modernize Legacy COBOL / Mainframe Systems?

- **Operational pain of maintaining legacy systems:** Core business rules stay locked inside nightly JCL/JES2 batch windows or TN3270 screens, slowing down real-time integrations with mobile apps, instant payments, and Open Finance.
- **High TCO (MIPS / MSU licensing):** Mainframe licensing scales with peak CPU consumption; exposing legacy engines to digital channels drives steep monthly costs compared to serverless runtimes that scale to zero.
- **Workforce scarcity:** Engineers fluent in COBOL, JCL, CICS, VSAM, and MVS/z/OS are retiring rapidly, creating severe operational risk around tribal knowledge.
- **Time-to-market:** Exposing credit rules via OpenAPI/REST and running nightly closings on Cloud Run Jobs lets teams ship product changes in days while proving 100% numeric parity against the legacy compiler (*Strangler Fig Pattern*).

---

## 2. Architecture

### 2.1 Target Architecture on Google Cloud (Cloud Run Services + Cloud Run Jobs)

![Modernization architecture from IBM Mainframe to Google Cloud Serverless](./docs/images/en/architecture-modernization-gcp.png)

### 2.2 Agentic Modernization Workflow (Antigravity Swarm)

![Antigravity Swarm workflow for COBOL to Java 21 modernization](./docs/images/en/flow-antigravity-swarm.png)

### 2.3 Execution Sequence Diagrams

- **Mainframe COBOL (`LOANCALC` / `LOANBAT`):**  
  ![Mainframe COBOL sequence diagram](./docs/images/en/sequence-cobol-mainframe.png)
- **Java 21 REST API & Cloud Run Job:**  
  ![Java 21 REST API and Cloud Run Jobs sequence diagram](./docs/images/en/sequence-java-api-batch.png)

---

## 3. Legacy COBOL Programs & Running on the Mainframe (Hercules MVS 3.8j)

### 3.1 Business Rules (`LOANCALC.cbl` & `LOANBAT.cbl`)
Both [`mainframe/cobol/LOANCALC.cbl`](./mainframe/cobol/LOANCALC.cbl) and [`mainframe/cobol/LOANBAT.cbl`](./mainframe/cobol/LOANBAT.cbl) read 80-byte fixed-width cards from `SYSIN`:
- **Eligibility validation (`2200-VALIDATE-AND-CALCULATE`):**
  - Principal outside `[1,000.00 .. 500,000.00]` → `REJECTED` / `INVALID_AMOUNT`
  - Term outside `[6 .. 360]` months → `REJECTED` / `INVALID_TERM`
  - Credit score `< 500` → `REJECTED` / `LOW_CREDIT_SCORE`
- **Risk tiering (`2300-ASSIGN-RISK-TIER`):**
  - Score `>= 750` → Tier `A` (`8.50%`) | `650..749` → Tier `B` (`12.50%`) | `500..649` → Tier `C` (`18.50%`)
- **Fixed-point calculation (`2400-COMPUTE-LOAN`):**
  - Origination fee: `1.50%` of principal (`ROUNDED`, 2 decimals)
  - Monthly rate: `annual rate / 12` (`ROUNDED`, **6 decimal places** — `PIC 9V9(06)`)
  - Total interest: `(principal + fee) * monthly rate * term` (`ROUNDED`, 2 decimals)
  - Monthly payment: `(principal + fee + interest) / term` (`ROUNDED`, 2 decimals)
- **DTI check (`2500-EVALUATE-DTI`):** If `monthly payment > 30% of monthly income` → `MANUAL_REVIEW` / `HIGH_DTI_RATIO`; otherwise → `APPROVED` / `OK`.
- **Nightly EOD Totals (`LOANBAT.cbl`):** Accumulates status counts and approved principal/payable totals into `BATCHSUM|<TOTAL>|<APPROVED>|<REVIEW>|<REJECTED>|<SUM_PRINCIPAL>|<SUM_PAYABLE>`.

### 3.2 Interacting with the Emulated Mainframe (Hercules TK5)

```bash
docker compose up -d mainframe-tk5
docker compose logs -f mainframe-tk5   # Wait for $HASP395 BSPSETPF ENDED (~15s)
```

- **Hercules Web Console:** [http://localhost:8038](http://localhost:8038)
- **TN3270 Terminal:** Connect `c3270` / `x3270` to `localhost:3270` (`HERC01` / `CUL8TR`)
- **Submit JCL via IBM 3505 Socket Card Reader (port `3505`):**
  ```bash
  nc localhost 3505 < mainframe/jcl/LOANCALC.jcl
  nc localhost 3505 < mainframe/jcl/LOANBAT.jcl
  docker exec mainframe-tk5 grep -E "LOANRES\||BATCHSUM\|" /opt/tk5/prt/prt00e.txt
  ```

---

## 4. Converting COBOL to Java 21 with Antigravity Swarm (`/swarm`)

We used two parallel Swarm workers with disjoint file scopes and explicit OOP requirements:

```text
/swarm Modernize mainframe/cobol/LOANCALC.cbl (and mainframe/jcl/LOANCALC.jcl) into a
Java 21 + Spring Boot 3 REST API under java-api/.

1. cobol-analyst (exclusive scope: docs/):
   - Read LOANCALC.cbl and LOANCALC.jcl and generate docs/COBOL_TO_JAVA_SPEC.md with the full
     WORKING-STORAGE map, paragraph-by-paragraph mapping, ROUNDED -> RoundingMode.HALF_UP rules,
     and step-by-step calculations for all 7 GO.SYSIN scenarios.

2. java-api-builder (exclusive scope: java-api/src/):
   - Follow exact LOANCALC.cbl logic and BigDecimal HALF_UP precision (scale 6 rate, scale 2 money).
   - Apply OOP & clean architecture best practices: SRP, immutable Java 21 records and Value Objects,
     constructor injection, GlobalExceptionHandler (RFC 7807 ProblemDetail), OpenAPI/Swagger,
     Actuator health, JUnit 5 unit tests, and @WebMvcTest slice tests.
   - Validate with `mvn -B clean test package`.
```

Full specification generated by `cobol-analyst`: [`docs/COBOL_TO_JAVA_SPEC.md`](./docs/COBOL_TO_JAVA_SPEC.md).

---

## 5. Running Locally with Docker Compose & Parity Tests

```bash
docker compose build
docker compose run --rm parity-tests
docker compose down
```

> **Tip (macOS / BuildKit TLS proxy):** If BuildKit reports a certificate error on `auth.docker.io`, pull the base images first and disable BuildKit:
> ```bash
> docker pull praths/mvs-tk5:latest
> docker pull maven:3.9.9-eclipse-temurin-21
> docker pull eclipse-temurin:21-jre-jammy
> docker pull python:3.12-slim
> DOCKER_BUILDKIT=0 COMPOSE_DOCKER_CLI_BUILD=0 docker compose build
> docker compose run --rm parity-tests
> docker compose down
> ```

### Validated Parity Results (`10 passed in 12.07s`)

| Customer | Status | Reason | Tier | Annual Rate | Fee | Interest | Total Payable | Monthly Payment |
| :--- | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `CUST000001` | `APPROVED` | `OK` | `A` | `0.0850` | `150.00` | `1725.42` | `11875.42` | `494.81` |
| `CUST000002` | `APPROVED` | `OK` | `B` | `0.1250` | `750.00` | `19031.86` | `69781.86` | `1938.39` |
| `CUST000003` | `APPROVED` | `OK` | `C` | `0.1850` | `375.00` | `18777.91` | `44152.91` | `919.85` |
| `CUST000004` | `MANUAL_REVIEW` | `HIGH_DTI_RATIO` | `A` | `0.0850` | `1200.00` | `6901.68` | `88101.68` | `7341.81` |
| `CUST000005` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| `CUST000006` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| `CUST000007` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |

- **EOD Batch Job (`LOANBAT.jcl` vs `loan-batch-job`):** exact trailer match:
  `BATCHSUM|00007|00003|00001|00003|00000085000.00|00000125810.19`

### Try the REST API Interactively

```bash
docker compose up -d mainframe-tk5 loan-api
curl -s -X POST http://localhost:8081/api/v1/loans/simulate \
  -H "Content-Type: application/json" \
  -d '{"customerId":"CUST000001","principal":10000.00,"termMonths":24,"creditScore":780,"annualIncome":120000.00}' \
  | python3 -m json.tool
```

- **Swagger UI:** [http://localhost:8081/swagger-ui.html](http://localhost:8081/swagger-ui.html)
- **Actuator Health:** [http://localhost:8081/actuator/health](http://localhost:8081/actuator/health)

---

## 6. Deploying to Google Cloud Run (REST API + Cloud Run Jobs)

### 6.1 Prerequisites

```bash
export PROJECT_ID="your-gcp-project"
export REGION="us-east1"

gcloud services enable \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  cloudscheduler.googleapis.com \
  --project="${PROJECT_ID}" \
  --quiet
```

### 6.2 Deploy `loan-api` as a Cloud Run Service

```bash
gcloud run deploy loan-api \
  --project="${PROJECT_ID}" \
  --source=./java-api \
  --region="${REGION}" \
  --port=8080 \
  --memory=512Mi \
  --cpu=1 \
  --allow-unauthenticated \
  --quiet
```

*(For private/internal APIs, replace `--allow-unauthenticated` with `--no-allow-unauthenticated`.)*

### 6.3 Deploy & Schedule `loan-batch-job` on Cloud Run Jobs

```bash
export BUCKET_NAME="${PROJECT_ID}-loan-batch"

gcloud storage buckets create "gs://${BUCKET_NAME}" \
  --project="${PROJECT_ID}" \
  --location="${REGION}" \
  --quiet

gcloud storage cp ./java-batch-job/sample-data/loans_eod.dat \
  "gs://${BUCKET_NAME}/input/loans_eod.dat" \
  --project="${PROJECT_ID}" \
  --quiet

gcloud run jobs deploy loan-batch-job \
  --project="${PROJECT_ID}" \
  --source=./java-batch-job \
  --region="${REGION}" \
  --tasks=1 \
  --max-retries=2 \
  --task-timeout=10m \
  --memory=512Mi \
  --cpu=1 \
  --add-volume=name=batch-data,type=cloud-storage,bucket="${BUCKET_NAME}" \
  --add-volume-mount=volume=batch-data,mount-path=/data \
  --set-env-vars="BATCH_INPUT_FILE=/data/input/loans_eod.dat,BATCH_OUTPUT_FILE=/data/output/loans_eod_out.txt" \
  --quiet

gcloud run jobs execute loan-batch-job \
  --project="${PROJECT_ID}" \
  --region="${REGION}" \
  --wait \
  --quiet
```

Schedule nightly execution at 02:00 with **Cloud Scheduler**:

```bash
export SA_EMAIL="batch-scheduler@${PROJECT_ID}.iam.gserviceaccount.com"

gcloud scheduler jobs create http loan-batch-eod-nightly \
  --project="${PROJECT_ID}" \
  --location="${REGION}" \
  --schedule="0 2 * * *" \
  --time-zone="America/Sao_Paulo" \
  --uri="https://run.googleapis.com/v2/projects/${PROJECT_ID}/locations/${REGION}/jobs/loan-batch-job:run" \
  --http-method=POST \
  --oauth-service-account-email="${SA_EMAIL}" \
  --quiet
```

---

## Subdirectories & System Boundaries

- **`mainframe`**: [`./mainframe/README.md`](./mainframe/README.md) — Legacy COBOL-74 programs (`LOANCALC.cbl`, `LOANBAT.cbl`), MVS 3.8j JCL jobs (`LOANCALC.jcl`, `LOANBAT.jcl`), and Python TCP 3505 submission/parsing utility (`submit_jcl.py`).
- **`java-api`**: [`./java-api/README.md`](./java-api/README.md) — Modernized Java 21 + Spring Boot 3.4.3 REST API generated by Antigravity Swarm, ready for **Cloud Run Services**.
- **`java-batch-job`**: [`./java-batch-job/README.md`](./java-batch-job/README.md) — Nightly EOD Java 21 batch job (`web-application-type: none`) migrated from `LOANBAT.cbl`, ready for **Cloud Run Jobs**.
- **`docs`**: [`./docs/COBOL_TO_JAVA_SPEC.md`](./docs/COBOL_TO_JAVA_SPEC.md) — Formal modernization specification produced by `cobol-analyst`.
- **`tests`**: [`./tests/test_parity.py`](./tests/test_parity.py) — End-to-end `pytest` parity suite validating both REST API and Cloud Run Job outputs against real MVS 3.8j execution.

## Global Invariants

- **Strict Arithmetic Parity:** Both `java-api` and `java-batch-job` must preserve exact COBOL fixed-point scales (scale `6` on monthly interest rate, scale `2` on monetary values) and `RoundingMode.HALF_UP`.
- **COBOL/JCL Sync:** Embedded source code inside `mainframe/jcl/LOANCALC.jcl` and `mainframe/jcl/LOANBAT.jcl` must stay synchronized with `mainframe/cobol/LOANCALC.cbl` and `mainframe/cobol/LOANBAT.cbl`.
- **Test Dataset Consistency:** The 7 records in `GO.SYSIN`, `java-batch-job/sample-data/loans_eod.dat`, and `tests/test_parity.py` must stay aligned.

## Global Side Effects

- **`docker-compose.yml`**: Creates bridge network `modernization-net`, volumes `tk5-prt`, `tk5-log`, `tk5-dasd-usr`, and `batch-output`, and exposes ports `3270`, `8038`, `3505`, and `${LOAN_API_PORT:-8081}`.

## System Verification

- Run: `docker compose build && docker compose run --rm parity-tests && docker compose down`
