# java-api

## Overview

API REST modernizada em **Java 21 + Spring Boot 3.4.3** gerada pelo **Antigravity Swarm** (`cobol-analyst` + `java-api-builder`) a partir do programa legado `mainframe/cobol/LOANCALC.cbl`. Substitui o processamento batch via cartões de 80 bytes por endpoints HTTP/JSON síncronos (individual e em lote), documentação interativa OpenAPI/Swagger e observabilidade via Spring Boot Actuator, preservando 100% de paridade numérica com o mainframe.

## Interface

- [`src/main/java/com/modernization/loan/LoanApiApplication.java`](./src/main/java/com/modernization/loan/LoanApiApplication.java): Ponto de entrada Spring Boot (`main`).
- [`src/main/java/com/modernization/loan/controller/LoanSimulationController.java`](./src/main/java/com/modernization/loan/controller/LoanSimulationController.java):
  - `POST /api/v1/loans/simulate` (`simulate(LoanSimulationRequest)`): Simula um empréstimo individual.
  - `POST /api/v1/loans/simulate/batch` (`simulateBatch(List<LoanSimulationRequest>)`): Simula um lote de empréstimos (equivalente ao `GO.SYSIN` do mainframe).
- [`src/main/java/com/modernization/loan/service/LoanCalculationService.java`](./src/main/java/com/modernization/loan/service/LoanCalculationService.java):
  - `simulate(LoanSimulationRequest) -> LoanSimulationResponse`
  - `simulateBatch(List<LoanSimulationRequest>) -> List<LoanSimulationResponse>`
- [`src/main/java/com/modernization/loan/dto/LoanSimulationRequest.java`](./src/main/java/com/modernization/loan/dto/LoanSimulationRequest.java): Record imutável (`customerId`, `principal`, `termMonths`, `creditScore`, `annualIncome`) com validações Bean Validation (`@NotBlank`, `@NotNull`).
- [`src/main/java/com/modernization/loan/dto/LoanSimulationResponse.java`](./src/main/java/com/modernization/loan/dto/LoanSimulationResponse.java): Record imutável (`customerId`, `status`, `reason`, `riskTier`, `annualInterestRate`, `originationFee`, `totalInterest`, `totalPayable`, `monthlyPayment`).
- [`src/main/java/com/modernization/loan/exception/GlobalExceptionHandler.java`](./src/main/java/com/modernization/loan/exception/GlobalExceptionHandler.java): Trata `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` e `HttpMessageNotReadableException` retornando `ProblemDetail` (RFC 7807, HTTP 400).
- [`src/main/resources/application.yml`](./src/main/resources/application.yml): Porta `8080`, Actuator `/actuator/health` e Swagger UI em `/swagger-ui.html`.

## Invariants

- [`LoanCalculationService.java:37-38`]: Toda aritmética financeira utiliza `BigDecimal` com `RoundingMode.HALF_UP` (equivalente ao `ROUNDED` do COBOL) — nunca `double`/`float` e nunca `HALF_EVEN`.
- [`LoanCalculationService.java:75-81`]: `monthlyRate` **deve** ser arredondado para `MONTHLY_RATE_SCALE = 6` antes da multiplicação que gera `totalInterest` (escala `MONEY_SCALE = 2`), garantindo paridade exata com `WS-MONTHLY-RATE PIC 9V9(06)`.
- [`LoanCalculationService.java:50-61`]: A ordem das validações (`INVALID_AMOUNT` -> `INVALID_TERM` -> `LOW_CREDIT_SCORE`) espelha exatamente `2200-VALIDATE-AND-CALCULATE` no COBOL.
- [`LoanCalculationService.java:141-153`]: Registros rejeitados retornam `riskTier = "-"`, `annualInterestRate = 0.0000` e todos os valores monetários zerados (`0.00`).
- [`LoanCalculationService.java:100-106`]: Comprometimento de renda (DTI) estritamente maior que 30% (`monthlyPayment > maxPayment`) resulta em `MANUAL_REVIEW` / `HIGH_DTI_RATIO`; igual ou menor resulta em `APPROVED` / `OK`.

## Side Effects

- [`LoanApiApplication.java`]: Inicia servidor HTTP embarcado (Tomcat) escutando na porta `8080` (exposta no host via `${LOAN_API_PORT:-8081}` no `docker-compose.yml`).
- Serviço puramente stateless em memória: não realiza chamadas de rede externas, escrita em disco ou mutação de banco de dados.

## Verification

- Run (via Docker): `docker run --rm -v "$(pwd)/java-api:/app" -w /app maven:3.9.9-eclipse-temurin-21 mvn -B clean test`
- Run (paridade ponta a ponta): `docker compose up --abort-on-container-exit --exit-code-from parity-tests`
