# Technical Modernization Specification: COBOL (`LOANCALC`) → Java 21 / Spring Boot 3

> **Legacy Program:** `LOANCALC` ([`LOANCALC.cbl`](../mainframe/cobol/LOANCALC.cbl))  
> **JCL Job:** `LOANCALC` ([`LOANCALC.jcl`](../mainframe/jcl/LOANCALC.jcl)) — Cataloged Proc `COBUCLG` (`IKFCBL00` Compiler, Linkage Editor, and `GO` Step)  
> **Legacy Environment:** IBM OS/VS COBOL (ANSI-74) on MVS 3.8j (Hercules TK5)  
> **Modernized Target:** Java 21 + Spring Boot 3 REST API (`com.modernization.loan`)

---

## Overview

`LOANCALC` is a batch loan simulation, risk-tier pricing, and credit approval engine. It reads 80-byte fixed-width records from `SYSIN` until hitting the `EOF` sentinel (or blank `IN-CUSTOMER-ID`), runs sequential eligibility validations, assigns a credit risk tier (`A`, `B`, or `C`), calculates origination fee, monthly simple interest, total payable, and monthly payment using fixed-point decimal arithmetic, evaluates the Debt-to-Income (DTI) ratio, and writes pipe-delimited (`|`) lines prefixed with `LOANRES|` to `SYSOUT`.

> [!NOTE]
> **ANSI-74 Numeric Literal Rule (`IKFCBL00`):**
> In IBM OS/VS COBOL, numeric `VALUE` literals on fields with implied decimals (`PIC 9(09)V99`) must include an explicit decimal point (`VALUE 1000.00.` and `VALUE 500000.00.`) so the compiler aligns them correctly at `V`. Both `LOANCALC.cbl` and `LOANCALC.jcl` follow this rule.

---

## 1. Complete `WORKING-STORAGE` Field Map

### 1.1 Control Flow

| Level | COBOL Field | `PIC` Clause | Initial Value | Java Equivalent | Description |
| :---: | :--- | :--- | :--- | :--- | :--- |
| `01` | `WS-EOF-FLAG` | `PIC X(01)` | `'N'` | `boolean` (implicit in list/stream iteration) | End-of-file indicator for `SYSIN`. |
| `88` | `END-OF-INPUT` | — | `VALUE 'Y'` | `UNTIL` loop termination condition | True when `IN-CUSTOMER-ID` is `'EOF       '` or `SPACES`. |

---

### 1.2 `SYSIN` Fixed-Width Input Layout (`WS-IN-RECORD` — 80 bytes)

Each input card is exactly **80 bytes** (`DISPLAY` format, no physical decimal point; implied decimals via `V99`).

| Level | COBOL Field | `PIC` | Position (1-based) | Length (bytes) | Decimal Scale | Java Equivalent (`LoanSimulationRequest`) | JSON Field | Example (`CUST000001`) |
| :---: | :--- | :--- | :---: | :---: | :---: | :--- | :--- | :--- |
| `05` | `IN-CUSTOMER-ID` | `PIC X(10)` | `01–10` | `10` | — | `String customerId` | `customerId` | `"CUST000001"` |
| `05` | `IN-PRINCIPAL` | `PIC 9(09)V99` | `11–21` | `11` | `2` (max `999999999.99`) | `BigDecimal principal` | `principal` | `00001000000` → `10000.00` |
| `05` | `IN-TERM-MONTHS` | `PIC 9(03)` | `22–24` | `3` | `0` (`000`–`999`) | `Integer termMonths` | `termMonths` | `024` → `24` |
| `05` | `IN-CREDIT-SCORE` | `PIC 9(03)` | `25–27` | `3` | `0` (`000`–`999`) | `Integer creditScore` | `creditScore` | `780` → `780` |
| `05` | `IN-ANNUAL-INCOME` | `PIC 9(09)V99` | `28–38` | `11` | `2` (max `999999999.99`) | `BigDecimal annualIncome` | `annualIncome` | `00012000000` → `120000.00` |
| `05` | `IN-FILLER` | `PIC X(42)` | `39–80` | `42` | — | *(ignored)* | *(not mapped)* | 42 spaces (`SPACES`) |
| — | **Total `WS-IN-RECORD`** | — | **`01–80`** | **`80`** | — | `record LoanSimulationRequest(...)` | JSON object | — |

**Visual representation of an 80-byte card:**
```text
Pos:  1        10 11        21 22 24 25 27 28        38 39                                      80
      |---------||-----------||---||---||-----------||------------------------------------------|
Data: CUST000001  00001000000  024  780  00012000000  (42 spaces)
      CUSTOMERID  PRINCIPAL    TERM SCR  ANNUAL_INC   FILLER
```

---

### 1.3 Business Constants (`WS-CONSTANTS`)

| Level | COBOL Constant | `PIC` | `VALUE` | Business Value | Scale | Java Equivalent |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| `05` | `C-MIN-PRINCIPAL` | `PIC 9(09)V99` | `1000.00` | `1000.00` | `2` | `new BigDecimal("1000.00")` |
| `05` | `C-MAX-PRINCIPAL` | `PIC 9(09)V99` | `500000.00` | `500000.00` | `2` | `new BigDecimal("500000.00")` |
| `05` | `C-MIN-TERM` | `PIC 9(03)` | `006` | `6` | `0` | `6` (`int`) |
| `05` | `C-MAX-TERM` | `PIC 9(03)` | `360` | `360` | `0` | `360` (`int`) |
| `05` | `C-MIN-SCORE` | `PIC 9(03)` | `500` | `500` | `0` | `500` (`int`) |
| `05` | `C-TIER-A-SCORE` | `PIC 9(03)` | `750` | `750` | `0` | `750` (`int`) |
| `05` | `C-TIER-B-SCORE` | `PIC 9(03)` | `650` | `650` | `0` | `650` (`int`) |
| `05` | `C-RATE-TIER-A` | `PIC 9V9(04)` | `0.0850` | `0.0850` (8.50% p.a.) | `4` | `new BigDecimal("0.0850")` |
| `05` | `C-RATE-TIER-B` | `PIC 9V9(04)` | `0.1250` | `0.1250` (12.50% p.a.) | `4` | `new BigDecimal("0.1250")` |
| `05` | `C-RATE-TIER-C` | `PIC 9V9(04)` | `0.1850` | `0.1850` (18.50% p.a.) | `4` | `new BigDecimal("0.1850")` |
| `05` | `C-FEE-RATE` | `PIC 9V9(04)` | `0.0150` | `0.0150` (1.50%) | `4` | `new BigDecimal("0.0150")` |
| `05` | `C-MAX-DTI-RATIO` | `PIC 9V9(02)` | `0.30` | `0.30` (30%) | `2` | `new BigDecimal("0.30")` |

---

### 1.4 Working Fields (`WS-WORK-FIELDS`)

All fields below are reset in `2100-RESET-WORK-FIELDS` before processing each card.

| Level | COBOL Variable | `PIC` | Reset (`2100`) | Decimal Scale | Java Equivalent | Role |
| :---: | :--- | :--- | :--- | :---: | :--- | :--- |
| `05` | `WS-STATUS` | `PIC X(13)` | `SPACES` | — | `String status` | Final decision: `APPROVED`, `MANUAL_REVIEW`, or `REJECTED`. |
| `05` | `WS-REASON` | `PIC X(16)` | `SPACES` | — | `String reason` | Decision reason (`OK`, `HIGH_DTI_RATIO`, etc.). |
| `05` | `WS-RISK-TIER` | `PIC X(01)` | `'-'` | — | `String riskTier` | Risk tier (`A`, `B`, `C`, or `-` when rejected). |
| `05` | `WS-ANNUAL-RATE` | `PIC 9V9(04)` | `ZERO` | `4` | `BigDecimal annualInterestRate` | Annual interest rate assigned by tier. |
| `05` | `WS-MONTHLY-RATE` | `PIC 9V9(06)` | `ZERO` | `6` | `BigDecimal monthlyRate` (local) | Intermediate monthly rate (`annualRate / 12`, `HALF_UP`, scale 6). |
| `05` | `WS-FEE-AMOUNT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal originationFee` | Origination fee (`1.50%` of `principal`). |
| `05` | `WS-FINANCED-AMOUNT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal financedAmount` (local) | Financed base (`principal + originationFee`). |
| `05` | `WS-TOTAL-INTEREST` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal totalInterest` | Total simple interest over the term. |
| `05` | `WS-TOTAL-PAYABLE` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal totalPayable` | Total amount payable (`financedAmount + totalInterest`). |
| `05` | `WS-MONTHLY-PAYMENT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal monthlyPayment` | Monthly payment (`totalPayable / termMonths`). |
| `05` | `WS-MONTHLY-INCOME` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal monthlyIncome` (local) | Monthly income (`annualIncome / 12`, `HALF_UP`, scale 2). |
| `05` | `WS-MAX-PAYMENT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal maxPayment` (local) | DTI ceiling (`monthlyIncome * 0.30`). |

---

### 1.5 `SYSOUT` Output Layout (`WS-OUT-LINE` — 110 bytes)

Each `DISPLAY WS-OUT-LINE` emits exactly **110 bytes** delimited by `|` and prefixed with `LOANRES|`.

| Position (1-based) | Length | COBOL Field | `PIC` | Source | Java Equivalent (`LoanSimulationResponse`) | JSON Field | Format / Scale |
| :---: | :---: | :--- | :--- | :--- | :--- | :--- | :--- |
| `01–08` | `8` | `FILLER` | `PIC X(08)` | `'LOANRES|'` | *(not applicable in JSON)* | — | Fixed parsing prefix |
| `09–18` | `10` | `OUT-CUSTOMER-ID` | `PIC X(10)` | `IN-CUSTOMER-ID` | `String customerId` | `customerId` | Trimmed string |
| `19` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `20–32` | `13` | `OUT-STATUS` | `PIC X(13)` | `WS-STATUS` | `String status` | `status` | Trimmed string |
| `33` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `34–49` | `16` | `OUT-REASON` | `PIC X(16)` | `WS-REASON` | `String reason` | `reason` | Trimmed string |
| `50` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `51` | `1` | `OUT-RISK-TIER` | `PIC X(01)` | `WS-RISK-TIER` | `String riskTier` | `riskTier` | `"A"`, `"B"`, `"C"`, or `"-"` |
| `52` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `53–58` | `6` | `OUT-ANNUAL-RATE` | `PIC 9.9999` | `WS-ANNUAL-RATE` | `BigDecimal annualInterestRate` | `annualInterestRate` | Scale `4` (e.g., `0.0850`) |
| `59` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `60–71` | `12` | `OUT-FEE-AMOUNT` | `PIC 9(09).99` | `WS-FEE-AMOUNT` | `BigDecimal originationFee` | `originationFee` | Scale `2` (e.g., `150.00`) |
| `72` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `73–84` | `12` | `OUT-TOTAL-INTEREST` | `PIC 9(09).99` | `WS-TOTAL-INTEREST` | `BigDecimal totalInterest` | `totalInterest` | Scale `2` (e.g., `1725.42`) |
| `85` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `86–97` | `12` | `OUT-TOTAL-PAYABLE` | `PIC 9(09).99` | `WS-TOTAL-PAYABLE` | `BigDecimal totalPayable` | `totalPayable` | Scale `2` (e.g., `11875.42`) |
| `98` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimiter |
| `99–110` | `12` | `OUT-MONTHLY-PAYMENT` | `PIC 9(09).99` | `WS-MONTHLY-PAYMENT` | `BigDecimal monthlyPayment` | `monthlyPayment` | Scale `2` (e.g., `494.81`) |

---

## 2. Paragraph-by-Paragraph Mapping (`0000-MAIN` to `2900-WRITE-OUTPUT`)

| COBOL Paragraph | Lines (`LOANCALC.cbl`) | Legacy Responsibility | Java Class / Method | Modernization Notes |
| :--- | :---: | :--- | :--- | :--- |
| `0000-MAIN` | `77–82` | Prints `LOANCALC-START`, reads first card (`1000`), loops `2000` until `END-OF-INPUT`, prints `LOANCALC-END`, and exits (`STOP RUN`). | `LoanApiApplication.main(...)` + `LoanSimulationController.simulateBatch(...)` | Replaces `SYSIN`/`SYSOUT` batch loop with synchronous HTTP endpoints (`POST /api/v1/loans/simulate` and `/batch`). |
| `1000-READ-INPUT` | `84–89` | Clears `WS-IN-RECORD`, reads 80 bytes via `ACCEPT ... FROM SYSIN`, sets `WS-EOF-FLAG = 'Y'` on `'EOF       '` or `SPACES`. | Jackson JSON deserialization to `LoanSimulationRequest` / `List<LoanSimulationRequest>` | No `EOF` sentinel in REST; JSON array length bounds the batch. Validation handled via `@Valid` + `GlobalExceptionHandler`. |
| `2000-PROCESS-RECORD` | `91–95` | Orchestrates one record: reset (`2100`), validate/calculate (`2200 THRU 2200-EXIT`), write (`2900`), read next (`1000`). | `LoanCalculationService.simulate(LoanSimulationRequest)` | Stateless service: each call processes one immutable `LoanSimulationRequest` and returns an immutable `LoanSimulationResponse`. |
| `2100-RESET-WORK-FIELDS` | `97–108` | Resets all numeric `WS-WORK-FIELDS` to `ZERO`, clears `WS-STATUS`/`WS-REASON`, sets `WS-RISK-TIER = '-'`. | Method-local variables + `rejected(...)` helper | Eliminates shared mutable `WORKING-STORAGE` state, ensuring thread safety across concurrent HTTP requests. |
| `2200-VALIDATE-AND-CALCULATE` | `110–130` | Checks principal, term, and score in strict order; on failure sets `REJECTED` + reason and jumps to `2200-EXIT`. Otherwise invokes `2300`, `2400`, `2500`. | `LoanCalculationService.simulate(...)` guard clauses with early `return` | Replaces `GO TO 2200-EXIT` with clean early returns while preserving exact validation precedence. |
| `2200-EXIT` | `131–132` | `EXIT` anchor required by ANSI-74 `GO TO` inside `PERFORM ... THRU`. | *(implicit in Java `return`)* | Absorbed by structured method returns. |
| `2300-ASSIGN-RISK-TIER` | `134–144` | Maps `IN-CREDIT-SCORE` to Tier `A` (`>= 750`), `B` (`>= 650`), or `C` (`< 650`) and assigns `WS-ANNUAL-RATE`. | `LoanCalculationService.assignRiskTier(int creditScore)` | Returns immutable Value Object `RiskAssignment(tier, annualRate)` with scale 4. |
| `2400-COMPUTE-LOAN` | `146–158` | Computes origination fee, financed amount, monthly rate, total interest, total payable, and monthly payment. | `LoanCalculationService.simulate(...)` (`BigDecimal` block) | Uses `BigDecimal` + `RoundingMode.HALF_UP` with identical intermediate scales (6 for monthly rate, 2 for money). |
| `2500-EVALUATE-DTI` | `160–170` | Computes `WS-MONTHLY-INCOME` (`annualIncome / 12`) and `WS-MAX-PAYMENT` (`monthlyIncome * 0.30`); flags `MANUAL_REVIEW`/`HIGH_DTI_RATIO` if exceeded. | `LoanCalculationService.simulate(...)` DTI check | Exact comparison via `monthlyPayment.compareTo(maxPayment) > 0`. |
| `2900-WRITE-OUTPUT` | `172–182` | Copies fields into edited masks (`9.9999` and `9(09).99`) in `WS-OUT-LINE` and prints to `SYSOUT`. | `LoanSimulationResponse` construction + Jackson JSON serialization | Returns HTTP `200 OK` with normalized JSON fields. |

---

## 3. Business Rules, Risk Tiers, Rounding, and Decision Codes

### 3.1 Validation Precedence (`2200-VALIDATE-AND-CALCULATE`)

Validations **must** execute in this exact order (short-circuit on first failure):

| Order | Rule | Rejection Condition | Valid Range | `status` | `reason` | `riskTier` | Numeric Fields |
| :---: | :--- | :--- | :--- | :--- | :--- | :---: | :--- |
| **1** | Loan Principal | `principal < 1000.00` or `principal > 500000.00` | `[1000.00, 500000.00]` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` / `0.00` |
| **2** | Term in Months | `termMonths < 6` or `termMonths > 360` | `[6, 360]` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` / `0.00` |
| **3** | Credit Score | `creditScore < 500` | `[500, 999]` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` / `0.00` |

### 3.2 Risk Tiers (`2300-ASSIGN-RISK-TIER`)

| Tier (`WS-RISK-TIER`) | COBOL Condition | `creditScore` Range | Annual Rate (`WS-ANNUAL-RATE`) | Rounded Monthly Rate (`WS-MONTHLY-RATE`, scale 6) |
| :---: | :--- | :---: | :---: | :---: |
| **`A`** | `IN-CREDIT-SCORE NOT < 750` | `>= 750` | `0.0850` (8.50% p.a.) | `0.007083` (`0.0850 / 12 = 0.007083333...`) |
| **`B`** | `IN-CREDIT-SCORE NOT < 650` | `650` to `749` | `0.1250` (12.50% p.a.) | `0.010417` (`0.1250 / 12 = 0.010416666...`) |
| **`C`** | `ELSE` (guaranteed `>= 500`) | `500` to `649` | `0.1850` (18.50% p.a.) | `0.015417` (`0.1850 / 12 = 0.015416666...`) |

### 3.3 Formulas & Rounding Rules (`2400` and `2500`)

In ANSI-74 COBOL, `ROUNDED` on unsigned `PIC 9` fields maps directly to **`RoundingMode.HALF_UP`** in Java:

| Step | Paragraph | COBOL Expression | `ROUNDED`? | Scale | Exact Java (`BigDecimal`) |
| :---: | :---: | :--- | :---: | :---: | :--- |
| **1** | `2400` | `WS-FEE-AMOUNT ROUNDED = IN-PRINCIPAL * C-FEE-RATE` | Yes | `2` | `principal.multiply(FEE_RATE).setScale(2, RoundingMode.HALF_UP)` |
| **2** | `2400` | `WS-FINANCED-AMOUNT = IN-PRINCIPAL + WS-FEE-AMOUNT` | No (exact) | `2` | `principal.add(feeAmount).setScale(2, RoundingMode.HALF_UP)` |
| **3** | `2400` | `WS-MONTHLY-RATE ROUNDED = WS-ANNUAL-RATE / 12` | Yes | `6` | `annualRate.divide(BigDecimal.valueOf(12), 6, RoundingMode.HALF_UP)` |
| **4** | `2400` | `WS-TOTAL-INTEREST ROUNDED = WS-FINANCED-AMOUNT * WS-MONTHLY-RATE * IN-TERM-MONTHS` | Yes | `2` | `financedAmount.multiply(monthlyRate).multiply(BigDecimal.valueOf(termMonths)).setScale(2, RoundingMode.HALF_UP)` |
| **5** | `2400` | `WS-TOTAL-PAYABLE = WS-FINANCED-AMOUNT + WS-TOTAL-INTEREST` | No (exact) | `2` | `financedAmount.add(totalInterest).setScale(2, RoundingMode.HALF_UP)` |
| **6** | `2400` | `WS-MONTHLY-PAYMENT ROUNDED = WS-TOTAL-PAYABLE / IN-TERM-MONTHS` | Yes | `2` | `totalPayable.divide(BigDecimal.valueOf(termMonths), 2, RoundingMode.HALF_UP)` |
| **7** | `2500` | `WS-MONTHLY-INCOME ROUNDED = IN-ANNUAL-INCOME / 12` | Yes | `2` | `annualIncome.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP)` |
| **8** | `2500` | `WS-MAX-PAYMENT ROUNDED = WS-MONTHLY-INCOME * C-MAX-DTI-RATIO` | Yes | `2` | `monthlyIncome.multiply(MAX_DTI_RATIO).setScale(2, RoundingMode.HALF_UP)` |

> [!IMPORTANT]
> **Critical Precision Invariants:**
> 1. **Scale-6 intermediate monthly rate:** Step 4 must multiply by the rounded 6-decimal `monthlyRate` (`0.007083`, `0.010417`, `0.015417`), not the unrounded ratio `annualRate / 12` (avoids an `$0.08` drift in `CUST000001`).
> 2. **`RoundingMode.HALF_UP` (not `HALF_EVEN`):** In `CUST000002`, `69781.86 / 36 = 1938.385` rounds to **`1938.39`** under `HALF_UP`; `HALF_EVEN` would produce `1938.38`.
> 3. **DTI boundary:** Strictly greater (`>`). When `monthlyPayment == maxPayment` (exactly 30%), the loan is **`APPROVED`**.

---

## 4. The 7 `GO.SYSIN` Test Scenarios (`LOANCALC.jcl`)

| # | `customerId` | Raw `GO.SYSIN` Card (38 bytes + 42 spaces) | `principal` | `termMonths` | `creditScore` | `annualIncome` | `status` | `reason` | `riskTier` | `annualInterestRate` | `originationFee` | `totalInterest` | `totalPayable` | `monthlyPayment` |
| :-: | :--- | :--- | ---: | ---: | ---: | ---: | :--- | :--- | :-: | ---: | ---: | ---: | ---: | ---: |
| 1 | `CUST000001` | `CUST0000010000100000002478000012000000` | `10000.00` | `24` | `780` | `120000.00` | `APPROVED` | `OK` | `A` | `0.0850` | `150.00` | `1725.42` | `11875.42` | `494.81` |
| 2 | `CUST000002` | `CUST0000020000500000003670000018000000` | `50000.00` | `36` | `700` | `180000.00` | `APPROVED` | `OK` | `B` | `0.1250` | `750.00` | `19031.86` | `69781.86` | `1938.39` |
| 3 | `CUST000003` | `CUST0000030000250000004855000006000000` | `25000.00` | `48` | `550` | `60000.00` | `APPROVED` | `OK` | `C` | `0.1850` | `375.00` | `18777.91` | `44152.91` | `919.85` |
| 4 | `CUST000004` | `CUST0000040000800000001276000004800000` | `80000.00` | `12` | `760` | `48000.00` | `MANUAL_REVIEW` | `HIGH_DTI_RATIO` | `A` | `0.0850` | `1200.00` | `6901.68` | `88101.68` | `7341.81` |
| 5 | `CUST000005` | `CUST0000050000005000001280000010000000` | `500.00` | `12` | `800` | `100000.00` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| 6 | `CUST000006` | `CUST0000060000150000000375000012000000` | `15000.00` | `3` | `750` | `120000.00` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| 7 | `CUST000007` | `CUST0000070000150000002445000012000000` | `15000.00` | `24` | `450` | `120000.00` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |

*(Card 8 contains `EOF`, triggering `END-OF-INPUT` without emitting a `LOANRES|` line.)*
