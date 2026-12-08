# Agentic Modernization in Practice: accelerating Mainframe COBOL migration to Java 21 on Google Cloud Run with cent-for-cent parity

*By **Carlos Barbero** — Google Developer Expert & Google Cloud Ambassador (App Modernization)*

Anyone who has worked inside a bank, insurer, or large retailer knows the legacy dilemma firsthand. Core credit rules, billing engines, and end-of-day accounting still run on COBOL programs written decades ago inside IBM mainframes. Those systems are reliable and rarely go down, yet keeping them running gets more expensive and slower every year.

Licensing bills grow with MIPS and MSU consumption during peak hours. When a bank launches a new mobile app or connects to Open Finance, query volume jumps and the mainframe bill follows right behind. At the same time, the engineers who know COBOL, JCL, JES2, and VSAM are retiring. Hiring replacements takes months, and critical business rules often live in the heads of a handful of people. When a product team wants to tweak an interest formula or expose a real-time loan simulator, they run straight into 80-byte fixed-width files, TN3270 green screens, and rigid nightly batch windows.

In this article, we walk through a working technical lab — with the full source code available at [github.com/carlosrgomes/migration-cobol-java](https://github.com/carlosrgomes/migration-cobol-java) — that you can run on your own laptop with Docker Compose. Instead of faking COBOL with a mock script, we boot a real IBM S/370 mainframe emulator (Hercules running MVS 3.8j TK5), compile two genuine ANSI-74 COBOL programs with the `IKFCBL00` compiler, and use the Antigravity Swarm to generate the modernized Java 21 + Spring Boot 3 codebase. The online engine becomes a REST API ready for Cloud Run, the nightly batch becomes a Cloud Run Job, and an automated Python test suite verifies that both sides match down to the exact cent.

---

## Target architecture: from IBM S/370 to Google Cloud Serverless

A common mistake in modernization projects is trying to force every legacy workload into an HTTP API. Mainframes run two very different execution patterns: synchronous requests that answer channels in real time, and nightly batch jobs that crunch entire files and exit when done.

On Google Cloud, each pattern maps cleanly to a serverless runtime that scales to zero when idle:

![Modernization architecture from IBM Mainframe to Google Cloud Serverless](./docs/images/en/architecture-modernization-gcp.png)

The online engine (`LOANCALC.cbl`) becomes a **Cloud Run Service** in Java 21 (`loan-api`), serving JSON requests from mobile apps, web portals, and partners. The nightly end-of-day job (`LOANBAT.jcl`), which previously relied on JCL, JES2, and DASD datasets, moves to a **Cloud Run Job** (`loan-batch-job`). Cloud Scheduler replaces the mainframe job scheduler, Cloud Storage mounted via GCS FUSE replaces input and output datasets, and Cloud Logging collects the output that used to go to the `SYSOUT` line printer.

---

## What the legacy COBOL programs actually do

To test the migration on a realistic financial workload, we wrote two IBM OS/VS COBOL (ANSI-74) programs compatible with the MVS 3.8j compiler:

- `LOANCALC.cbl`: loan simulation and credit approval engine.
- `LOANBAT.cbl`: end-of-day (EOD) batch consolidation job that runs the exact same calculation across a batch file and prints a reconciliation trailer (`BATCHSUM|`) with counts by status and total approved financial volume.

Both programs read 80-byte fixed-width cards from `SYSIN`, just like classic mainframe sequential datasets. Each line packs five fields side by side with no delimiters and no physical decimal point in the file:

| Columns | COBOL Field | PIC Clause | Meaning | Example |
| :--- | :--- | :--- | :--- | :--- |
| 1 to 10 | `IN-CUSTOMER-ID` | `PIC X(10)` | Customer identifier | `CUST000001` |
| 11 to 21 | `IN-PRINCIPAL` | `PIC 9(09)V99` | Requested principal (2 implied decimals) | `00001000000` (`10000.00`) |
| 22 to 24 | `IN-TERM-MONTHS` | `PIC 9(03)` | Term in months | `024` (`24` months) |
| 25 to 27 | `IN-CREDIT-SCORE` | `PIC 9(03)` | Credit score (0 to 999) | `780` |
| 28 to 38 | `IN-ANNUAL-INCOME` | `PIC 9(09)V99` | Gross annual income | `00012000000` (`120000.00`) |
| 39 to 80 | `IN-FILLER` | `PIC X(42)` | Padding to 80 bytes | spaces |

For every card read, the engine runs four sequential steps:

1. **Eligibility validation (`2200-VALIDATE-AND-CALCULATE`):** if principal falls outside `1,000.00` to `500,000.00`, it rejects with `INVALID_AMOUNT`. If term falls outside `6` to `360` months, it rejects with `INVALID_TERM`. If credit score is below `500`, it rejects with `LOW_CREDIT_SCORE`. Rejected records output zero for all monetary fields.
2. **Risk tiering (`2300-ASSIGN-RISK-TIER`):** scores of `750` or higher receive Tier `A` (`8.50%` annual rate); `650` to `749` receive Tier `B` (`12.50%`); `500` to `649` receive Tier `C` (`18.50%`).
3. **Fixed-point math (`2400-COMPUTE-LOAN`):** charges a `1.50%` origination fee on principal, adds the fee to form the financed amount, divides the annual rate by 12 keeping **6 decimal places** (`PIC 9V9(06)`), computes total interest over the term, and divides total payable by the term to get the monthly payment. Every calculation uses COBOL `ROUNDED`.
4. **Debt-to-income check (`2500-EVALUATE-DTI`):** divides annual income by 12 and takes `30%` as the monthly payment ceiling. If the monthly payment exceeds that cap, the decision becomes `MANUAL_REVIEW` (`HIGH_DTI_RATIO`); otherwise it returns `APPROVED` (`OK`).

### Sequence diagram and internals of the COBOL programs

The sequence diagram below traces the exact execution order inside the mainframe, from the moment an 80-byte card enters `SYSIN` until the final line lands on the `prt00e.txt` printer spool:

![Sequence diagram of the Mainframe COBOL execution flow (LOANCALC and LOANBAT)](./docs/images/en/sequence-cobol-mainframe.png)

Looking closer at each legacy program clarifies what we are migrating:

**How `LOANCALC.cbl` (and `LOANCALC.jcl`) works:** execution starts in `0000-MAIN`, prints `LOANCALC-START`, reads the first card via `1000-READ-INPUT`, and enters `PERFORM 2000-PROCESS-RECORD UNTIL END-OF-INPUT`. The loop runs until it hits a card with `EOF` or blank spaces in `IN-CUSTOMER-ID`. Before evaluating a record, `2100-RESET-WORK-FIELDS` explicitly resets every variable in `WORKING-STORAGE`. COBOL has no local function scope like Java; forgetting to clear `WS-FEE-AMOUNT` or `WS-TOTAL-PAYABLE` between cards causes a rejected customer to inherit leftover numbers from the previous customer. Next, `2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT` checks eligibility limits; on failure it sets `REJECTED` and jumps straight to `2200-EXIT`. Eligible records flow through `2300-ASSIGN-RISK-TIER`, `2400-COMPUTE-LOAN`, and `2500-EVALUATE-DTI`. At the end of each pass, `2900-WRITE-OUTPUT` copies the numbers into edited fields with explicit decimal points (`PIC 9(09).99`) and writes `LOANRES|...` to `SYSOUT`. In JCL, the cataloged procedure `COBUCLG` automates three steps in MVS 3.8j: compile with `IKFCBL00`, link-edit with `IEWL`, and execute (`GO`) reading test cards from `GO.SYSIN`.

**What `LOANBAT.cbl` (and `LOANBAT.jcl`) adds:** the nightly batch program keeps the exact same calculation logic as `LOANCALC` and introduces `WS-TOTALS` plus two reconciliation paragraphs. On every record, `2000-PROCESS-RECORD` increments `WS-TOT-RECORDS` and runs `2800-ACCUMULATE-TOTALS` right after the credit decision. Approved loans increment `WS-TOT-APPROVED` and add `IN-PRINCIPAL` to `WS-SUM-PRINCIPAL` and `WS-TOTAL-PAYABLE` to `WS-SUM-PAYABLE`. Manual reviews and rejections increment only their respective counters (`WS-TOT-REVIEW` and `WS-TOT-REJECTED`), keeping approved financial totals clean. Once `EOF` is reached, `3000-WRITE-SUMMARY` prints a single trailer line (`BATCHSUM|<TOTAL>|<APPROVED>|<REVIEW>|<REJECTED>|<SUM_PRINCIPAL>|<SUM_PAYABLE>`) and stops the program with `STOP RUN`.

Here is the core calculation from `mainframe/cobol/LOANCALC.cbl`:

```cobol
       2300-ASSIGN-RISK-TIER.
           IF IN-CREDIT-SCORE NOT < C-TIER-A-SCORE
               MOVE 'A'           TO WS-RISK-TIER
               MOVE C-RATE-TIER-A TO WS-ANNUAL-RATE
           ELSE
               IF IN-CREDIT-SCORE NOT < C-TIER-B-SCORE
                   MOVE 'B'           TO WS-RISK-TIER
                   MOVE C-RATE-TIER-B TO WS-ANNUAL-RATE
               ELSE
                   MOVE 'C'           TO WS-RISK-TIER
                   MOVE C-RATE-TIER-C TO WS-ANNUAL-RATE.

       2400-COMPUTE-LOAN.
           COMPUTE WS-FEE-AMOUNT ROUNDED =
               IN-PRINCIPAL * C-FEE-RATE.
           COMPUTE WS-FINANCED-AMOUNT =
               IN-PRINCIPAL + WS-FEE-AMOUNT.
           COMPUTE WS-MONTHLY-RATE ROUNDED =
               WS-ANNUAL-RATE / 12.
           COMPUTE WS-TOTAL-INTEREST ROUNDED =
               WS-FINANCED-AMOUNT * WS-MONTHLY-RATE * IN-TERM-MONTHS.
           COMPUTE WS-TOTAL-PAYABLE =
               WS-FINANCED-AMOUNT + WS-TOTAL-INTEREST.
           COMPUTE WS-MONTHLY-PAYMENT ROUNDED =
               WS-TOTAL-PAYABLE / IN-TERM-MONTHS.

       2500-EVALUATE-DTI.
           COMPUTE WS-MONTHLY-INCOME ROUNDED =
               IN-ANNUAL-INCOME / 12.
           COMPUTE WS-MAX-PAYMENT ROUNDED =
               WS-MONTHLY-INCOME * C-MAX-DTI-RATIO.
           IF WS-MONTHLY-PAYMENT > WS-MAX-PAYMENT
               MOVE 'MANUAL_REVIEW'  TO WS-STATUS
               MOVE 'HIGH_DTI_RATIO' TO WS-REASON
           ELSE
               MOVE 'APPROVED'       TO WS-STATUS
               MOVE 'OK'             TO WS-REASON.
```

And the JCL wrapper (`mainframe/jcl/LOANCALC.jcl`) that feeds 7 test scenarios into `GO.SYSIN`:

```jcl
//LOANCALC JOB (ACCT),'LOAN SIMULATOR',
//             CLASS=A,MSGCLASS=A,MSGLEVEL=(1,1),
//             USER=HERC01,PASSWORD=CUL8TR
//STEP1    EXEC COBUCLG,PARM.COB='LOAD,NODECK'
//COB.SYSIN DD *
       ... (LOANCALC.cbl source code) ...
/*
//GO.SYSOUT DD SYSOUT=A
//GO.SYSIN  DD *
CUST0000010000100000002478000012000000
CUST0000020000500000003670000018000000
CUST0000030000250000004855000006000000
CUST0000040000800000001276000004800000
CUST0000050000005000001280000010000000
CUST0000060000150000000375000012000000
CUST0000070000150000002445000012000000
EOF
/*
//
```

When `praths/mvs-tk5` starts in Docker Compose, Hercules completes the MVS 3.8j IPL in about 15 seconds, exposing port `3270` for TN3270 terminals, port `3505` for the virtual IBM 3505 card reader, and port `8038` for the web console:

![Hercules Web Console running MVS 3.8j inside Docker Compose](./docs/images/print-hercules-console.png)

Sending the JCL over TCP (`nc localhost 3505 < mainframe/jcl/LOANCALC.jcl`) triggers JES2 to compile and run the job on emulated S/370 hardware and print the output to the virtual IBM 1403 printer (`prt00e.txt`):

```text
LOANCALC-START
LOANRES|CUST000001|APPROVED     |OK              |A|0.0850|000000150.00|000001725.42|000011875.42|000000494.81
LOANRES|CUST000002|APPROVED     |OK              |B|0.1250|000000750.00|000019031.86|000069781.86|000001938.39
LOANRES|CUST000003|APPROVED     |OK              |C|0.1850|000000375.00|000018777.91|000044152.91|000000919.85
LOANRES|CUST000004|MANUAL_REVIEW|HIGH_DTI_RATIO  |A|0.0850|000001200.00|000006901.68|000088101.68|000007341.81
LOANRES|CUST000005|REJECTED     |INVALID_AMOUNT  |-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
LOANRES|CUST000006|REJECTED     |INVALID_TERM    |-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
LOANRES|CUST000007|REJECTED     |LOW_CREDIT_SCORE|-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
LOANCALC-END
```

---

## Generating the Java 21 API with Antigravity Swarm and OOP best practices

Rewriting COBOL by hand tends to fail in one of two ways: either you translate line by line and end up with "COBOL in Java syntax" (a single giant class full of mutable fields), or you rewrite freely and introduce rounding drifts that fail financial audits.

To avoid both traps, we ran the **Antigravity Swarm** (`/swarm`) with two specialist agents working in parallel directly on the legacy source:

![Antigravity Swarm workflow for COBOL to Java 21 modernization](./docs/images/en/flow-antigravity-swarm.png)

Good output starts with a precise prompt. The prompt below splits responsibilities between workers, restricts each worker to its own directory, and explicitly requires Object-Oriented Programming (OOP) practices such as Single Responsibility Principle (SRP), immutability with Java 21 `record` types, constructor injection, domain encapsulation, and `BigDecimal` fixed-point math:

```text
/swarm Modernize the legacy program mainframe/cobol/LOANCALC.cbl (and mainframe/jcl/LOANCALC.jcl)
into a Java 21 + Spring Boot 3 REST API under java-api/.

Spawn two parallel workers with disjoint file scopes:

1. cobol-analyst (exclusive scope: docs/):
   - Read mainframe/cobol/LOANCALC.cbl and mainframe/jcl/LOANCALC.jcl.
   - Produce docs/COBOL_TO_JAVA_SPEC.md containing:
     (a) Full WORKING-STORAGE map (80-byte SYSIN layout, PIC clauses, decimal scales) and Java/JSON mapping;
     (b) Paragraph-by-paragraph mapping (0000-MAIN through 2900-WRITE-OUTPUT);
     (c) Business rules, risk tiers A/B/C, and rounding rules (ROUNDED -> RoundingMode.HALF_UP);
     (d) Step-by-step calculation ledger for all 7 GO.SYSIN test scenarios.

2. java-api-builder (exclusive scope: java-api/src/):
   - Follow the exact business logic and numeric precision of LOANCALC.cbl.
   - Apply Object-Oriented Programming and clean architecture practices:
     * Single Responsibility Principle (SRP): controller limited to HTTP contracts,
       service encapsulating domain rules, centralized GlobalExceptionHandler (RFC 7807 ProblemDetail);
     * Immutable Java 21 `record` DTOs and internal Value Objects (such as RiskAssignment);
     * Constructor-based dependency injection only (no field injection);
     * 100% BigDecimal arithmetic with RoundingMode.HALF_UP, keeping scale 6 on monthly
       interest rate and scale 2 on monetary values (never use double or float);
     * Cohesive domain methods instead of procedural walls of code.
   - Expose POST /api/v1/loans/simulate and POST /api/v1/loans/simulate/batch with
     OpenAPI/Swagger (/swagger-ui.html) and Actuator (/actuator/health).
   - Write JUnit 5 unit tests covering all 7 JCL scenarios plus boundary cases,
     and @WebMvcTest slice tests for HTTP 200 and HTTP 400 ProblemDetail responses.
   - Verify with `mvn -B clean test package`.
```

### Why each part of the prompt matters

Splitting `cobol-analyst` and `java-api-builder` stops the coding agent from skimming the legacy code. While the analyst audits every `PIC` clause and documents the expected outputs in `docs/COBOL_TO_JAVA_SPEC.md`, the builder focuses on clean Java 21 design and tests.

Asking directly for OOP patterns prevents a literal procedural translation. Instead of a class holding 30 mutable fields mirroring `WORKING-STORAGE`, the generated Java uses immutable `record` contracts (`LoanSimulationRequest` and `LoanSimulationResponse`), a private `RiskAssignment(String tier, BigDecimal annualRate)` Value Object, constructor injection in the controller, and a centralized `GlobalExceptionHandler` returning RFC 7807 `ProblemDetail` payloads on validation errors.

Here is the core logic in `java-api/src/main/java/com/modernization/loan/service/LoanCalculationService.java`:

```java
@Service
public class LoanCalculationService {

    private static final BigDecimal C_MIN_PRINCIPAL = new BigDecimal("1000.00");
    private static final BigDecimal C_MAX_PRINCIPAL = new BigDecimal("500000.00");
    private static final int C_MIN_TERM = 6;
    private static final int C_MAX_TERM = 360;
    private static final int C_MIN_SCORE = 500;
    private static final int C_TIER_A_SCORE = 750;
    private static final int C_TIER_B_SCORE = 650;

    private static final BigDecimal C_RATE_TIER_A = new BigDecimal("0.0850");
    private static final BigDecimal C_RATE_TIER_B = new BigDecimal("0.1250");
    private static final BigDecimal C_RATE_TIER_C = new BigDecimal("0.1850");
    private static final BigDecimal C_FEE_RATE = new BigDecimal("0.0150");
    private static final BigDecimal C_MAX_DTI_RATIO = new BigDecimal("0.30");

    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final int MONEY_SCALE = 2;
    private static final int MONTHLY_RATE_SCALE = 6;

    public LoanSimulationResponse simulate(LoanSimulationRequest request) {
        String customerId = request.customerId().trim();
        BigDecimal principal = request.principal().setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        int termMonths = request.termMonths();
        int creditScore = request.creditScore();
        BigDecimal annualIncome = request.annualIncome().setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        if (principal.compareTo(C_MIN_PRINCIPAL) < 0 || principal.compareTo(C_MAX_PRINCIPAL) > 0) {
            return rejected(customerId, "INVALID_AMOUNT");
        }
        if (termMonths < C_MIN_TERM || termMonths > C_MAX_TERM) {
            return rejected(customerId, "INVALID_TERM");
        }
        if (creditScore < C_MIN_SCORE) {
            return rejected(customerId, "LOW_CREDIT_SCORE");
        }

        RiskAssignment risk = assignRiskTier(creditScore);

        BigDecimal feeAmount = principal.multiply(C_FEE_RATE).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal financedAmount = principal.add(feeAmount).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal monthlyRate = risk.annualRate().divide(TWELVE, MONTHLY_RATE_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalInterest = financedAmount
                .multiply(monthlyRate)
                .multiply(BigDecimal.valueOf(termMonths))
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalPayable = financedAmount.add(totalInterest).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal monthlyPayment = totalPayable.divide(BigDecimal.valueOf(termMonths), MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal monthlyIncome = annualIncome.divide(TWELVE, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal maxPayment = monthlyIncome.multiply(C_MAX_DTI_RATIO).setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        boolean highDti = monthlyPayment.compareTo(maxPayment) > 0;
        return new LoanSimulationResponse(
                customerId,
                highDti ? "MANUAL_REVIEW" : "APPROVED",
                highDti ? "HIGH_DTI_RATIO" : "OK",
                risk.tier(),
                risk.annualRate(),
                feeAmount,
                totalInterest,
                totalPayable,
                monthlyPayment
        );
    }

    private record RiskAssignment(String tier, BigDecimal annualRate) {}
}
```

The API boots with OpenAPI 3.1 documentation and Swagger UI at `http://localhost:8081/swagger-ui.html`:

![Swagger UI of the Java 21 Spring Boot Loan Calculation API](./docs/images/print-swagger-api.png)

### Sequence diagram and role of each Java 21 component

The sequence diagram below shows how both modernized runtimes execute — the synchronous Cloud Run API on top, and the nightly Cloud Run Job at the bottom:

![Sequence diagram of the Cloud Run REST API and Cloud Run Jobs nightly batch](./docs/images/en/sequence-java-api-batch.png)

Each component has a clear, narrow job:

**How `java-api` (Cloud Run Service) works:** HTTP traffic enters through `LoanSimulationController`, which exposes `POST /api/v1/loans/simulate` for single calls and `POST /api/v1/loans/simulate/batch` for JSON batches. Before any credit logic runs, Spring validates the request against the immutable `LoanSimulationRequest` record (`@NotBlank` and `@NotNull`). Malformed JSON or missing fields go straight to `GlobalExceptionHandler`, which returns HTTP 400 with a standard RFC 7807 `ProblemDetail` body listing each invalid field. Valid requests proceed to `LoanCalculationService.simulate()`. Notice how domain rejections stay separated from transport errors: a customer with a `450` credit score or a principal below `1,000.00` receives HTTP 200 with `status: "REJECTED"` and `reason: "LOW_CREDIT_SCORE"`, preserving the legacy credit engine contract. The batch endpoint (`simulateBatch`) simply maps over the list calling `simulate()`, with zero duplicated formulas.

**How `java-batch-job` (Cloud Run Jobs) works:** `LoanBatchJobApplication` starts Spring Boot with `spring.main.web-application-type: none` — no Tomcat server and no open port. Because it implements `CommandLineRunner`, `run()` immediately reads `BATCH_INPUT_FILE`, `BATCH_OUTPUT_FILE`, `CLOUD_RUN_TASK_INDEX`, and `CLOUD_RUN_TASK_COUNT` (automatically injected by Cloud Run Jobs) and invokes `LoanBatchProcessor.processFile()`. The processor streams the 80-byte fixed-width file directly from the GCS FUSE mount at `/data`. To restore the two implied decimal places from COBOL's `PIC 9(09)V99`, `parseImpliedDecimal()` parses the raw digits into `BigDecimal` and divides by `100` with `RoundingMode.HALF_UP`. At the end of the batch, it writes every `LOANRES|` line plus the `BATCHSUM|` trailer to `/data/output/`, logs the summary to `stdout` (Cloud Logging), and shuts down cleanly via `SpringApplication.exit` with exit code `0`.

### Four real COBOL-74 pitfalls caught by running the actual mainframe

Compiling with `IKFCBL00` on Hercules MVS 3.8j alongside the `cobol-analyst` audit surfaced four subtle issues that never show up in mock demos:

1. **`VALUE` literals without an explicit decimal point in IBM OS/VS COBOL:** `cobol-analyst` caught that `C-MIN-PRINCIPAL PIC 9(09)V99 VALUE 00000100000.` is parsed by `IKFCBL00` as `100000.00` instead of `1000.00`, because numeric `VALUE` literals align on the explicit decimal point. Changing it to `VALUE 1000.00.` fixed the threshold.
2. **Mandatory 6-decimal intermediate scale on monthly rate:** if Java kept unrounded precision on `0.0850 / 12` instead of rounding to 6 decimal places (`0.007083`), `CUST000001` would produce `1725.50` in interest instead of `1725.42` — an 8-cent drift.
3. **`HALF_UP` versus `HALF_EVEN` (Banker's Rounding):** for `CUST000002`, the exact monthly payment is `69781.86 / 36 = 1938.385`. COBOL `ROUNDED` rounds halves up to `1938.39`; `HALF_EVEN` would produce `1938.38` and fail parity.
4. **COBOL-74 `PERFORM ... THRU ...-EXIT`:** on the first MVS 3.8j run, a `GO TO 2200-EXIT` inside a paragraph invoked without `THRU 2200-EXIT` jumped past the `PERFORM` return point and stopped the batch on the very first rejected card. Changing the call to `PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.` fixed it immediately.

---

## Migrating the nightly batch (`LOANBAT`) to Cloud Run Jobs

Not every COBOL program belongs behind an HTTP endpoint. Our nightly `LOANBAT.jcl` processes an entire closing file, calculates every loan, and writes the `BATCHSUM|` trailer. Here is the heart of `java-batch-job/src/main/java/com/modernization/batch/LoanBatchProcessor.java`:

```java
public BatchSummary processFile(Path inputFile, Path outputFile) throws IOException {
    List<String> rawLines = Files.readAllLines(inputFile, StandardCharsets.UTF_8);
    List<String> outputLines = new ArrayList<>();
    outputLines.add("LOANBAT-START");

    int totalRecords = 0, totalApproved = 0, totalReview = 0, totalRejected = 0;
    BigDecimal sumPrincipal = ZERO_MONEY, sumPayable = ZERO_MONEY;

    for (String line : rawLines) {
        String padded = String.format("%-80s", line);
        String customerId = padded.substring(0, 10).trim();
        if (customerId.isEmpty() || "EOF".equals(customerId)) {
            break;
        }

        totalRecords++;
        BigDecimal principal = parseImpliedDecimal(padded.substring(10, 21));
        int termMonths = Integer.parseInt(padded.substring(21, 24).trim());
        int creditScore = Integer.parseInt(padded.substring(24, 27).trim());
        BigDecimal annualIncome = parseImpliedDecimal(padded.substring(27, 38));

        RecordResult res = evaluate(customerId, principal, termMonths, creditScore, annualIncome);
        outputLines.add(res.toLoanResLine());

        switch (res.status()) {
            case "APPROVED" -> {
                totalApproved++;
                sumPrincipal = sumPrincipal.add(principal).setScale(2, RoundingMode.HALF_UP);
                sumPayable = sumPayable.add(res.totalPayable()).setScale(2, RoundingMode.HALF_UP);
            }
            case "MANUAL_REVIEW" -> totalReview++;
            default -> totalRejected++;
        }
    }

    BatchSummary summary = new BatchSummary(
            totalRecords, totalApproved, totalReview, totalRejected, sumPrincipal, sumPayable);
    outputLines.add(summary.toBatchSumLine());
    outputLines.add("LOANBAT-END");
    Files.write(outputFile, outputLines, StandardCharsets.UTF_8);
    return summary;
}
```

---

## Proving parity in Docker Compose (10/10 tests passing)

The confidence to retire a COBOL program in production comes from automated parity testing. With our `docker-compose.yml`, three commands build everything, boot MVS 3.8j, start `loan-api`, run `loan-batch-job`, and execute `parity-tests`:

```bash
docker compose build
docker compose run --rm parity-tests
docker compose down
```

`pytest` submits `LOANCALC.jcl` and `LOANBAT.jcl` to Hercules port `3505`, reads the real JES2 printer spool (`prt00e.txt`), and compares every single field against the Java REST API and the Cloud Run Job output file. All 10 tests pass in roughly 12 seconds:

```text
tests/test_parity.py::test_java_api_health PASSED
tests/test_parity.py::test_single_endpoint_matches_batch PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000001] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000002] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000003] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000004] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000005] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000006] PASSED
tests/test_parity.py::test_cobol_java_exact_parity[CUST000007] PASSED
tests/test_parity.py::test_cobol_loanbat_vs_java_cloud_run_job_parity
  [EOD BATCH JOB PARITY]
    COBOL MVS 3.8j LOANBAT : BATCHSUM|00007|00003|00001|00003|00000085000.00|00000125810.19
    Java 21 Cloud Run Job  : BATCHSUM|00007|00003|00001|00003|00000085000.00|00000125810.19
PASSED
============================= 10 passed in 12.07s ==============================
```

---

## Deploying to Google Cloud Run and Cloud Run Jobs

Once parity passes locally, shipping both containers to Google Cloud takes just a few `gcloud` commands.

### 1. Deploy the Java API (`loan-api`) as a Cloud Run Service

```bash
export PROJECT_ID="your-gcp-project"
export REGION="us-east1"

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

For internal or IAM-protected APIs, replace `--allow-unauthenticated` with `--no-allow-unauthenticated`.

### 2. Deploy and schedule the nightly batch (`loan-batch-job`) on Cloud Run Jobs

Create a Cloud Storage bucket and upload the 80-byte batch file:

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
```

Deploy the Cloud Run Job with the bucket mounted at `/data` via GCS FUSE, then run it on demand:

```bash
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

Finally, replace the mainframe nightly scheduler with a daily 02:00 Cloud Scheduler trigger:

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

## Where to go from here

Leaving COBOL behind does not require a multi-year big-bang rewrite. Isolating one well-defined domain — a credit calculator or an end-of-day closing routine — generating clean object-oriented Java with specialist agents, and validating every cent against the real legacy compiler lowers risk dramatically and gives your team a repeatable playbook for the next module.

Everything in this lab (`mainframe/`, `java-api/`, `java-batch-job/`, `tests/`, and `docker-compose.yml`) is available at [https://github.com/carlosrgomes/migration-cobol-java](https://github.com/carlosrgomes/migration-cobol-java), ready to clone and run locally:

```bash
git clone https://github.com/carlosrgomes/migration-cobol-java.git
cd migration-cobol-java
docker compose build
docker compose run --rm parity-tests
```

From here, you can plug in Cloud SQL or AlloyDB for persistence, turn on multi-task sharding with `--tasks` in Cloud Run Jobs for multi-million-row batches, or reuse the same Antigravity Swarm prompt pattern on the next COBOL program in your portfolio.
