# Especificação Técnica de Modernização: COBOL (`LOANCALC`) → Java 21 / Spring Boot 3

> **Programa Legado:** `LOANCALC` ([`LOANCALC.cbl`](../mainframe/cobol/LOANCALC.cbl))  
> **Job JCL:** `LOANCALC` ([`LOANCALC.jcl`](../mainframe/jcl/LOANCALC.jcl)) — Proc `COBUCLG` (Compilador `IKFCBL00`, Linkage Editor e Execução `GO`)  
> **Ambiente Legado:** IBM OS/VS COBOL (ANSI-74) em MVS 3.8j (Hercules TK5)  
> **Destino Modernizado:** API REST Java 21 + Spring Boot 3 (`com.modernization.loan`)

---

## Visão Geral

O programa `LOANCALC` é um motor batch de simulação, precificação por faixa de risco e aprovação de empréstimos pessoais. Ele lê registros posicionais de 80 bytes via `SYSIN` (até encontrar o sentinela `EOF` ou uma linha com `IN-CUSTOMER-ID` em branco), aplica regras sequenciais de validação, classifica o risco de crédito (`A`, `B` ou `C`), calcula tarifa de originação, juros simples mensais, valor total e parcela mensal em aritmética decimal de ponto fixo, avalia o comprometimento de renda (DTI — *Debt-to-Income*) e emite uma linha delimitada por pipe (`|`) com prefixo `LOANRES|` no `SYSOUT`.

> [!WARNING]
> **Achado Crítico de Compatibilidade ANSI-74 em `LOANCALC.cbl` (Linhas 29–30):**
> Nas constantes `C-MIN-PRINCIPAL` e `C-MAX-PRINCIPAL`:
> ```cobol
> 05  C-MIN-PRINCIPAL         PIC 9(09)V99 VALUE 00000100000.
> 05  C-MAX-PRINCIPAL         PIC 9(09)V99 VALUE 00050000000.
> ```
> Em **IBM OS/VS COBOL (ANSI-74)**, um literal numérico na cláusula `VALUE` **sem ponto decimal explícito** é tratado como número **inteiro** alinhado à direita da parte inteira (`V`). Assim:
> - `VALUE 00000100000` representa **`100000.00`** (cem mil), e não `1000.00` (mil).
> - `VALUE 00050000000` representa **`50000000.00`** (cinquenta milhões), e não `500000.00` (quinhentos mil).
>
> A intenção de negócio evidenciada pelos cenários de teste (`CUST000001` com `10000.00` aprovado e `CUST000005` com `500.00` rejeitado) é **`1000.00`** e **`500000.00`** — que em COBOL exigiriam `VALUE 1000.00.` e `VALUE 500000.00.` (assim como `0.0850`, `0.0150` e `0.30` nas linhas 36–40). Na execução real no compilador `IKFCBL00` (MVS 3.8j), os literais sem ponto decimal farão com que todos os registros com `principal < 100000.00` sejam rejeitados com `INVALID_AMOUNT`, exigindo correção do `VALUE` no COBOL/JCL para paridade real com os testes.

---

## 1. Mapa Completo de Campos `WORKING-STORAGE`

### 1.1 Controle de Fluxo

| Nível | Campo COBOL | Cláusula `PIC` | Valor Inicial | Equivalente Java | Descrição |
| :---: | :--- | :--- | :--- | :--- | :--- |
| `01` | `WS-EOF-FLAG` | `PIC X(01)` | `'N'` | `boolean` (implícito em iteração de lista/stream) | Indicador de fim de arquivo `SYSIN`. |
| `88` | `END-OF-INPUT` | — | `VALUE 'Y'` | Condição de parada do loop `UNTIL` | Verdadeiro quando `IN-CUSTOMER-ID` é `'EOF       '` ou `SPACES`. |

---

### 1.2 Layout Posicional de Entrada `SYSIN` (`WS-IN-RECORD` — 80 bytes)

Cada cartão/linha de entrada possui exatamente **80 bytes** em formato fixo (`DISPLAY`, sem ponto decimal físico; decimais implícitos via `V99`).

| Nível | Campo COBOL | `PIC` | Posição (1-based) | Tamanho (bytes) | Escala Decimal | Equivalente Java (`LoanSimulationRequest`) | Campo JSON | Exemplo (`CUST000001`) |
| :---: | :--- | :--- | :---: | :---: | :---: | :--- | :--- | :--- |
| `05` | `IN-CUSTOMER-ID` | `PIC X(10)` | `01–10` | `10` | — | `String customerId` | `customerId` | `"CUST000001"` |
| `05` | `IN-PRINCIPAL` | `PIC 9(09)V99` | `11–21` | `11` | `2` (máx. `999999999.99`) | `BigDecimal principal` | `principal` | `00001000000` → `10000.00` |
| `05` | `IN-TERM-MONTHS` | `PIC 9(03)` | `22–24` | `3` | `0` (`000`–`999`) | `Integer termMonths` | `termMonths` | `024` → `24` |
| `05` | `IN-CREDIT-SCORE` | `PIC 9(03)` | `25–27` | `3` | `0` (`000`–`999`) | `Integer creditScore` | `creditScore` | `780` → `780` |
| `05` | `IN-ANNUAL-INCOME` | `PIC 9(09)V99` | `28–38` | `11` | `2` (máx. `999999999.99`) | `BigDecimal annualIncome` | `annualIncome` | `00012000000` → `120000.00` |
| `05` | `IN-FILLER` | `PIC X(42)` | `39–80` | `42` | — | *(ignorado)* | *(não mapeado)* | 42 espaços (`SPACES`) |
| — | **Total `WS-IN-RECORD`** | — | **`01–80`** | **`80`** | — | `record LoanSimulationRequest(...)` | Objeto JSON | — |

**Representação visual do cartão de 80 bytes:**
```text
Pos:  1        10 11        21 22 24 25 27 28        38 39                                      80
      |---------||-----------||---||---||-----------||------------------------------------------|
Dado: CUST000001  00001000000  024  780  00012000000  (42 espaços em branco)
      CUSTOMERID  PRINCIPAL    TERM SCR  ANNUAL_INC   FILLER
```

---

### 1.3 Constantes de Negócio (`WS-CONSTANTS`)

| Nível | Constante COBOL | `PIC` | `VALUE` no Código | Valor de Negócio | Escala | Equivalente Java |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| `05` | `C-MIN-PRINCIPAL` | `PIC 9(09)V99` | `00000100000`\* | `1000.00` | `2` | `new BigDecimal("1000.00")` |
| `05` | `C-MAX-PRINCIPAL` | `PIC 9(09)V99` | `00050000000`\* | `500000.00` | `2` | `new BigDecimal("500000.00")` |
| `05` | `C-MIN-TERM` | `PIC 9(03)` | `006` | `6` | `0` | `6` (`int`) |
| `05` | `C-MAX-TERM` | `PIC 9(03)` | `360` | `360` | `0` | `360` (`int`) |
| `05` | `C-MIN-SCORE` | `PIC 9(03)` | `500` | `500` | `0` | `500` (`int`) |
| `05` | `C-TIER-A-SCORE` | `PIC 9(03)` | `750` | `750` | `0` | `750` (`int`) |
| `05` | `C-TIER-B-SCORE` | `PIC 9(03)` | `650` | `650` | `0` | `650` (`int`) |
| `05` | `C-RATE-TIER-A` | `PIC 9V9(04)` | `0.0850` | `0.0850` (8,50% a.a.) | `4` | `new BigDecimal("0.0850")` |
| `05` | `C-RATE-TIER-B` | `PIC 9V9(04)` | `0.1250` | `0.1250` (12,50% a.a.) | `4` | `new BigDecimal("0.1250")` |
| `05` | `C-RATE-TIER-C` | `PIC 9V9(04)` | `0.1850` | `0.1850` (18,50% a.a.) | `4` | `new BigDecimal("0.1850")` |
| `05` | `C-FEE-RATE` | `PIC 9V9(04)` | `0.0150` | `0.0150` (1,50%) | `4` | `new BigDecimal("0.0150")` |
| `05` | `C-MAX-DTI-RATIO` | `PIC 9V9(02)` | `0.30` | `0.30` (30%) | `2` | `new BigDecimal("0.30")` |

*\*Ver alerta na seção Visão Geral sobre o ponto decimal implícito em `C-MIN-PRINCIPAL` e `C-MAX-PRINCIPAL` no compilador ANSI-74.*

---

### 1.4 Variáveis de Trabalho (`WS-WORK-FIELDS`)

Todas as variáveis abaixo são reinicializadas em `2100-RESET-WORK-FIELDS` antes do processamento de cada registro.

| Nível | Variável COBOL | `PIC` | Reset (`2100`) | Escala Decimal | Equivalente Java | Papel no Cálculo |
| :---: | :--- | :--- | :--- | :---: | :--- | :--- |
| `05` | `WS-STATUS` | `PIC X(13)` | `SPACES` | — | `String status` | Decisão final: `APPROVED`, `MANUAL_REVIEW` ou `REJECTED`. |
| `05` | `WS-REASON` | `PIC X(16)` | `SPACES` | — | `String reason` | Motivo da decisão (`OK`, `HIGH_DTI_RATIO`, etc.). |
| `05` | `WS-RISK-TIER` | `PIC X(01)` | `'-'` | — | `String riskTier` | Faixa de risco (`A`, `B`, `C` ou `-` se rejeitado). |
| `05` | `WS-ANNUAL-RATE` | `PIC 9V9(04)` | `ZERO` | `4` | `BigDecimal annualInterestRate` | Taxa anual atribuída pela faixa de risco. |
| `05` | `WS-MONTHLY-RATE` | `PIC 9V9(06)` | `ZERO` | `6` | `BigDecimal monthlyRate` (local) | Taxa mensal intermediária (`annualRate / 12`, `HALF_UP`, escala 6). |
| `05` | `WS-FEE-AMOUNT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal originationFee` | Tarifa de originação (`1,50%` sobre `principal`). |
| `05` | `WS-FINANCED-AMOUNT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal financedAmount` (local) | Base financiada (`principal + originationFee`). |
| `05` | `WS-TOTAL-INTEREST` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal totalInterest` | Total de juros simples no período. |
| `05` | `WS-TOTAL-PAYABLE` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal totalPayable` | Montante total a pagar (`financedAmount + totalInterest`). |
| `05` | `WS-MONTHLY-PAYMENT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal monthlyPayment` | Valor da parcela mensal (`totalPayable / termMonths`). |
| `05` | `WS-MONTHLY-INCOME` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal monthlyIncome` (local) | Renda mensal (`annualIncome / 12`, `HALF_UP`, escala 2). |
| `05` | `WS-MAX-PAYMENT` | `PIC 9(09)V99` | `ZERO` | `2` | `BigDecimal maxPayment` (local) | Parcela máxima permitida pelo DTI (`monthlyIncome * 0.30`). |

---

### 1.5 Layout de Saída `SYSOUT` (`WS-OUT-LINE` — 110 bytes)

Cada linha emitida pelo `DISPLAY WS-OUT-LINE` tem exatamente **110 bytes** com delimitador `|` e prefixo fixo `LOANRES|`.

| Posição (1-based) | Tamanho | Campo COBOL | `PIC` | Origem | Equivalente Java (`LoanSimulationResponse`) | Campo JSON | Formato / Escala |
| :---: | :---: | :--- | :--- | :--- | :--- | :--- | :--- |
| `01–08` | `8` | `FILLER` | `PIC X(08)` | `'LOANRES|'` | *(não aplicável em JSON)* | — | Prefixo fixo de parsing |
| `09–18` | `10` | `OUT-CUSTOMER-ID` | `PIC X(10)` | `IN-CUSTOMER-ID` | `String customerId` | `customerId` | String (trimmed no JSON) |
| `19` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `20–32` | `13` | `OUT-STATUS` | `PIC X(13)` | `WS-STATUS` | `String status` | `status` | String (trimmed no JSON) |
| `33` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `34–49` | `16` | `OUT-REASON` | `PIC X(16)` | `WS-REASON` | `String reason` | `reason` | String (trimmed no JSON) |
| `50` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `51` | `1` | `OUT-RISK-TIER` | `PIC X(01)` | `WS-RISK-TIER` | `String riskTier` | `riskTier` | `"A"`, `"B"`, `"C"` ou `"-"` |
| `52` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `53–58` | `6` | `OUT-ANNUAL-RATE` | `PIC 9.9999` | `WS-ANNUAL-RATE` | `BigDecimal annualInterestRate` | `annualInterestRate` | Escala `4` (ex.: `0.0850`) |
| `59` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `60–71` | `12` | `OUT-FEE-AMOUNT` | `PIC 9(09).99` | `WS-FEE-AMOUNT` | `BigDecimal originationFee` | `originationFee` | Escala `2` (ex.: `150.00`) |
| `72` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `73–84` | `12` | `OUT-TOTAL-INTEREST` | `PIC 9(09).99` | `WS-TOTAL-INTEREST` | `BigDecimal totalInterest` | `totalInterest` | Escala `2` (ex.: `1725.42`) |
| `85` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `86–97` | `12` | `OUT-TOTAL-PAYABLE` | `PIC 9(09).99` | `WS-TOTAL-PAYABLE` | `BigDecimal totalPayable` | `totalPayable` | Escala `2` (ex.: `11875.42`) |
| `98` | `1` | `FILLER` | `PIC X(01)` | `'|'` | — | — | Delimitador |
| `99–110` | `12` | `OUT-MONTHLY-PAYMENT` | `PIC 9(09).99` | `WS-MONTHLY-PAYMENT` | `BigDecimal monthlyPayment` | `monthlyPayment` | Escala `2` (ex.: `494.81`) |

---

## 2. De-Para Parágrafo a Parágrafo (`0000-MAIN` até `2900-WRITE-OUTPUT`)

| Parágrafo COBOL | Linhas (`LOANCALC.cbl`) | Responsabilidade no Legado | Classe / Método Java Equivalente | Notas de Modernização |
| :--- | :---: | :--- | :--- | :--- |
| `0000-MAIN` | `77–82` | Exibe `LOANCALC-START`, lê o primeiro registro (`1000`), executa o loop `2000` até `END-OF-INPUT`, exibe `LOANCALC-END` e encerra (`STOP RUN`). | `LoanApiApplication.main(...)` + `LoanSimulationController.simulateBatch(...)` | Substitui o loop batch `SYSIN`/`SYSOUT` por requisições HTTP síncronas (`POST /api/v1/loans/simulate` e `/batch`). |
| `1000-READ-INPUT` | `84–89` | Limpa `WS-IN-RECORD`, lê 80 bytes via `ACCEPT ... FROM SYSIN` e marca `WS-EOF-FLAG = 'Y'` se `IN-CUSTOMER-ID` for `'EOF       '` ou `SPACES`. | Desserialização JSON via Jackson para `LoanSimulationRequest` / `List<LoanSimulationRequest>` | Não há sentinela `EOF` em REST; o tamanho da lista JSON delimita o lote. Validação sintática via `@Valid` + `GlobalExceptionHandler`. |
| `2000-PROCESS-RECORD` | `91–95` | Orquestra o ciclo de um registro: reset (`2100`), validação/cálculo (`2200`), escrita (`2900`) e leitura do próximo (`1000`). | `LoanCalculationService.simulate(LoanSimulationRequest)` | Em Java o serviço é *stateless*: cada chamada processa um `LoanSimulationRequest` e retorna um `LoanSimulationResponse` imutável. |
| `2100-RESET-WORK-FIELDS` | `97–108` | Zera todas as variáveis numéricas de `WS-WORK-FIELDS`, limpa `WS-STATUS`/`WS-REASON` e define `WS-RISK-TIER = '-'`. | Variáveis locais de escopo de método + factory method `LoanSimulationResponse.rejected(...)` | Elimina estado compartilhado mutável de `WORKING-STORAGE`, garantindo *thread-safety* para requisições concorrentes. |
| `2200-VALIDATE-AND-CALCULATE` | `110–130` | Valida limites de principal, prazo e score na ordem exata; em falha, define `REJECTED` + motivo e salta para `2200-EXIT`. Se válido, chama `2300`, `2400` e `2500`. | `LoanCalculationService.simulate(...)` (blocos de guarda com `return` antecipado) | `GO TO 2200-EXIT` é substituído por *early return* limpo, preservando estritamente a precedência das 3 validações. |
| `2200-EXIT` | `131–132` | Ponto de saída (`EXIT`) do parágrafo `2200-VALIDATE-AND-CALCULATE` exigido pelo `GO TO` em ANSI-74. | *(implícito no `return` do método Java)* | Sem equivalente direto; absorvido pelo fluxo estruturado de `return`. |
| `2300-ASSIGN-RISK-TIER` | `134–144` | Classifica `IN-CREDIT-SCORE` em faixa `A` (`>= 750`), `B` (`>= 650`) ou `C` (`< 650`) e atribui `WS-ANNUAL-RATE`. | `LoanCalculationService.assignRiskTier(int creditScore)` | Retorna um objeto/record ou `enum RiskTier` contendo o código (`A`/`B`/`C`) e a taxa anual `BigDecimal` (escala 4). |
| `2400-COMPUTE-LOAN` | `146–158` | Calcula tarifa (`WS-FEE-AMOUNT`), valor financiado (`WS-FINANCED-AMOUNT`), taxa mensal (`WS-MONTHLY-RATE`), juros totais (`WS-TOTAL-INTEREST`), total a pagar (`WS-TOTAL-PAYABLE`) e parcela (`WS-MONTHLY-PAYMENT`). | `LoanCalculationService.computeLoan(...)` | Usa `BigDecimal` com `RoundingMode.HALF_UP` e escalas idênticas passo a passo (6 casas para taxa mensal; 2 casas para valores monetários). |
| `2500-EVALUATE-DTI` | `160–170` | Calcula `WS-MONTHLY-INCOME` (`annualIncome / 12`) e `WS-MAX-PAYMENT` (`monthlyIncome * 0.30`); se `monthlyPayment > maxPayment`, marca `MANUAL_REVIEW`/`HIGH_DTI_RATIO`; senão `APPROVED`/`OK`. | `LoanCalculationService.evaluateDti(...)` | Comparação exata via `monthlyPayment.compareTo(maxPayment) > 0`. |
| `2900-WRITE-OUTPUT` | `172–182` | Move os campos de entrada e trabalho para `WS-OUT-LINE` (aplicando máscaras `9.9999` e `9(09).99`) e imprime no `SYSOUT`. | Construção de `LoanSimulationResponse` + serialização JSON pelo Spring MVC / Jackson | Retorna HTTP `200 OK` com payload JSON contendo os 9 campos normalizados. |

### Fluxograma de Execução

```mermaid
flowchart TD
    A["0000-MAIN / POST /simulate"] --> B["2100-RESET-WORK-FIELDS<br/>(riskTier='-', valores=0)"]
    B --> C{"principal &lt; 1000.00<br/>OU principal &gt; 500000.00?"}
    C -- Sim --> R1["REJECTED / INVALID_AMOUNT"]
    C -- Não --> D{"termMonths &lt; 6<br/>OU termMonths &gt; 360?"}
    D -- Sim --> R2["REJECTED / INVALID_TERM"]
    D -- Não --> E{"creditScore &lt; 500?"}
    E -- Sim --> R3["REJECTED / LOW_CREDIT_SCORE"]
    E -- Não --> F["2300-ASSIGN-RISK-TIER<br/>A (&gt;=750) | B (&gt;=650) | C (&lt;650)"]
    F --> G["2400-COMPUTE-LOAN<br/>(Fee, Financed, MonthlyRate, Interest, Total, Payment)"]
    G --> H["2500-EVALUATE-DTI<br/>monthlyPayment &gt; maxPayment (30% renda mensal)?"]
    H -- Sim --> M1["MANUAL_REVIEW / HIGH_DTI_RATIO"]
    H -- Não --> A1["APPROVED / OK"]
    R1 --> Z["2900-WRITE-OUTPUT / LoanSimulationResponse"]
    R2 --> Z
    R3 --> Z
    M1 --> Z
    A1 --> Z
```

---

## 3. Regras de Negócio, Faixas de Risco, Arredondamentos e Códigos

### 3.1 Regras de Validação (Ordem de Precedência em `2200-VALIDATE-AND-CALCULATE`)

As validações **devem** ser avaliadas estritamente nesta ordem (curto-circuito na primeira falha):

| Ordem | Regra | Condição de Rejeição | Limites Válidos | `status` | `reason` | `riskTier` | Campos Numéricos |
| :---: | :--- | :--- | :--- | :--- | :--- | :---: | :--- |
| **1** | Valor do Empréstimo | `principal < 1000.00` ou `principal > 500000.00` | `[1000.00, 500000.00]` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` / `0.00` |
| **2** | Prazo em Meses | `termMonths < 6` ou `termMonths > 360` | `[6, 360]` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` / `0.00` |
| **3** | Score de Crédito | `creditScore < 500` | `[500, 999]` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` / `0.00` |

> [!NOTE]
> Se uma requisição violar múltiplas regras simultaneamente (ex.: `principal = 500.00` e `creditScore = 400`), o motivo retornado será sempre o da **primeira regra violada** (`INVALID_AMOUNT`), espelhando o `GO TO 2200-EXIT` do COBOL.

---

### 3.2 Faixas de Risco (`2300-ASSIGN-RISK-TIER`)

Executado apenas quando `creditScore >= 500` e todas as validações anteriores passaram:

| Faixa (`WS-RISK-TIER`) | Condição COBOL | Intervalo de `creditScore` | Taxa Anual (`WS-ANNUAL-RATE`) | Taxa Mensal Arredondada (`WS-MONTHLY-RATE`, escala 6) |
| :---: | :--- | :---: | :---: | :---: |
| **`A`** | `IN-CREDIT-SCORE NOT < 750` | `>= 750` | `0.0850` (8,50% a.a.) | `0.007083` (`0.0850 / 12 = 0.007083333...`) |
| **`B`** | `IN-CREDIT-SCORE NOT < 650` | `650` a `749` | `0.1250` (12,50% a.a.) | `0.010417` (`0.1250 / 12 = 0.010416666...`) |
| **`C`** | `ELSE` (já garantido `>= 500`) | `500` a `649` | `0.1850` (18,50% a.a.) | `0.015417` (`0.1850 / 12 = 0.015416666...`) |

---

### 3.3 Fórmulas de Cálculo e Regras de Arredondamento (`2400` e `2500`)

No COBOL ANSI-74, a cláusula **`ROUNDED`** soma `0.5` na última casa decimal mantida (para valores positivos, como todos os campos `PIC 9` sem sinal deste programa), o que corresponde exatamente a **`RoundingMode.HALF_UP`** em Java (`java.math.RoundingMode`).

| Passo | Parágrafo | Expressão COBOL | `ROUNDED`? | Escala | Implementação Exata em Java (`BigDecimal`) |
| :---: | :---: | :--- | :---: | :---: | :--- |
| **1** | `2400` | `WS-FEE-AMOUNT ROUNDED = IN-PRINCIPAL * C-FEE-RATE` | Sim | `2` | `principal.multiply(FEE_RATE).setScale(2, RoundingMode.HALF_UP)` |
| **2** | `2400` | `WS-FINANCED-AMOUNT = IN-PRINCIPAL + WS-FEE-AMOUNT` | Não (exato) | `2` | `principal.add(feeAmount).setScale(2, RoundingMode.HALF_UP)` |
| **3** | `2400` | `WS-MONTHLY-RATE ROUNDED = WS-ANNUAL-RATE / 12` | Sim | `6` | `annualRate.divide(BigDecimal.valueOf(12), 6, RoundingMode.HALF_UP)` |
| **4** | `2400` | `WS-TOTAL-INTEREST ROUNDED = WS-FINANCED-AMOUNT * WS-MONTHLY-RATE * IN-TERM-MONTHS` | Sim | `2` | `financedAmount.multiply(monthlyRate).multiply(BigDecimal.valueOf(termMonths)).setScale(2, RoundingMode.HALF_UP)` |
| **5** | `2400` | `WS-TOTAL-PAYABLE = WS-FINANCED-AMOUNT + WS-TOTAL-INTEREST` | Não (exato) | `2` | `financedAmount.add(totalInterest).setScale(2, RoundingMode.HALF_UP)` |
| **6** | `2400` | `WS-MONTHLY-PAYMENT ROUNDED = WS-TOTAL-PAYABLE / IN-TERM-MONTHS` | Sim | `2` | `totalPayable.divide(BigDecimal.valueOf(termMonths), 2, RoundingMode.HALF_UP)` |
| **7** | `2500` | `WS-MONTHLY-INCOME ROUNDED = IN-ANNUAL-INCOME / 12` | Sim | `2` | `annualIncome.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP)` |
| **8** | `2500` | `WS-MAX-PAYMENT ROUNDED = WS-MONTHLY-INCOME * C-MAX-DTI-RATIO` | Sim | `2` | `monthlyIncome.multiply(MAX_DTI_RATIO).setScale(2, RoundingMode.HALF_UP)` |

> [!IMPORTANT]
> **Armadilhas Críticas de Precisão para Paridade Centavo a Centavo:**
> 1. **Uso obrigatório da taxa mensal arredondada (`WS-MONTHLY-RATE`, 6 casas):** O passo 4 multiplica `WS-FINANCED-AMOUNT` pela taxa mensal **já arredondada em 6 casas** (`0.007083`, `0.010417` ou `0.015417`), e **não** pela razão exata `annualRate / 12`. No cenário `CUST000001`, usar a razão exata geraria `1725.50` em vez de `1725.42` (divergência de `0.08`).
> 2. **`RoundingMode.HALF_UP` vs `HALF_EVEN`:** No cenário `CUST000002`, `69781.86 / 36 = 1938.385` exatos. Com `HALF_UP` (equivalente ao `ROUNDED` do COBOL), o resultado é **`1938.39`**; `HALF_EVEN` produziria erroneamente `1938.38`.
> 3. **Regra de fronteira do DTI:** A condição é `WS-MONTHLY-PAYMENT > WS-MAX-PAYMENT` (estritamente maior). Portanto, quando `monthlyPayment == maxPayment` (exatamente 30% da renda mensal), o empréstimo é **`APPROVED`** (`OK`).

---

### 3.4 Catálogo de Códigos de Decisão e Motivo

| `status` | `reason` | Condição | `riskTier` | Valores Financeiros Calculados? | HTTP Status (API REST) |
| :--- | :--- | :--- | :---: | :---: | :---: |
| `APPROVED` | `OK` | Passou em todas as validações e `monthlyPayment <= maxPayment` | `A`, `B` ou `C` | Sim | `200 OK` |
| `MANUAL_REVIEW` | `HIGH_DTI_RATIO` | Passou em todas as validações, mas `monthlyPayment > maxPayment` (> 30% da renda mensal) | `A`, `B` ou `C` | Sim | `200 OK` |
| `REJECTED` | `INVALID_AMOUNT` | `principal < 1000.00` ou `principal > 500000.00` | `-` | Não (zerados) | `200 OK` |
| `REJECTED` | `INVALID_TERM` | `termMonths < 6` ou `termMonths > 360` | `-` | Não (zerados) | `200 OK` |
| `REJECTED` | `LOW_CREDIT_SCORE` | `creditScore < 500` | `-` | Não (zerados) | `200 OK` |

*(Erros de contrato/payload nulo ou em branco retornam HTTP `400 Bad Request` no formato RFC 7807 `ProblemDetail` via `GlobalExceptionHandler`.)*

---

## 4. Os 7 Cenários de Teste do `GO.SYSIN` (`LOANCALC.jcl`)

### 4.1 Tabela Resumo dos 7 Cenários

| # | `customerId` | Registro Bruto `GO.SYSIN` (38 bytes úteis + 42 espaços) | `principal` | `termMonths` | `creditScore` | `annualIncome` | `status` | `reason` | `riskTier` | `annualInterestRate` | `originationFee` | `totalInterest` | `totalPayable` | `monthlyPayment` |
| :-: | :--- | :--- | ---: | ---: | ---: | ---: | :--- | :--- | :-: | ---: | ---: | ---: | ---: | ---: |
| 1 | `CUST000001` | `CUST0000010000100000002478000012000000` | `10000.00` | `24` | `780` | `120000.00` | `APPROVED` | `OK` | `A` | `0.0850` | `150.00` | `1725.42` | `11875.42` | `494.81` |
| 2 | `CUST000002` | `CUST0000020000500000003670000018000000` | `50000.00` | `36` | `700` | `180000.00` | `APPROVED` | `OK` | `B` | `0.1250` | `750.00` | `19031.86` | `69781.86` | `1938.39` |
| 3 | `CUST000003` | `CUST0000030000250000004855000006000000` | `25000.00` | `48` | `550` | `60000.00` | `APPROVED` | `OK` | `C` | `0.1850` | `375.00` | `18777.91` | `44152.91` | `919.85` |
| 4 | `CUST000004` | `CUST0000040000800000001276000004800000` | `80000.00` | `12` | `760` | `48000.00` | `MANUAL_REVIEW` | `HIGH_DTI_RATIO` | `A` | `0.0850` | `1200.00` | `6901.68` | `88101.68` | `7341.81` |
| 5 | `CUST000005` | `CUST0000050000005000001280000010000000` | `500.00` | `12` | `800` | `100000.00` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| 6 | `CUST000006` | `CUST0000060000150000000375000012000000` | `15000.00` | `3` | `750` | `120000.00` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| 7 | `CUST000007` | `CUST0000070000150000002445000012000000` | `15000.00` | `24` | `450` | `120000.00` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |

*(A linha 8 do `GO.SYSIN` contém `EOF`, acionando `END-OF-INPUT` sem emitir linha `LOANRES|`.)*

---

### 4.2 Memória de Cálculo Passo a Passo

#### Cenário 1 — `CUST000001` (Tier A Aprovado)
- **Entrada:** `principal = 10000.00`, `termMonths = 24`, `creditScore = 780`, `annualIncome = 120000.00`
- **Validação (`2200`):** `10000.00 ∈ [1000, 500000]` ✓ | `24 ∈ [6, 360]` ✓ | `780 >= 500` ✓
- **Faixa de Risco (`2300`):** `780 >= 750` → **`A`**, `WS-ANNUAL-RATE = 0.0850`
- **Cálculo (`2400`):**
  1. `WS-FEE-AMOUNT` = `10000.00 * 0.0150` = `150.0000` → **`150.00`**
  2. `WS-FINANCED-AMOUNT` = `10000.00 + 150.00` = **`10150.00`**
  3. `WS-MONTHLY-RATE` = `0.0850 / 12` = `0.007083333...` → **`0.007083`** (`HALF_UP`, escala 6)
  4. `WS-TOTAL-INTEREST` = `10150.00 * 0.007083 * 24` = `1725.4188` → **`1725.42`** (`HALF_UP`, escala 2)
  5. `WS-TOTAL-PAYABLE` = `10150.00 + 1725.42` = **`11875.42`**
  6. `WS-MONTHLY-PAYMENT` = `11875.42 / 24` = `494.8091666...` → **`494.81`** (`HALF_UP`, escala 2)
- **DTI (`2500`):**
  - `WS-MONTHLY-INCOME` = `120000.00 / 12` = **`10000.00`**
  - `WS-MAX-PAYMENT` = `10000.00 * 0.30` = **`3000.00`**
  - `494.81 <= 3000.00` → **`APPROVED`** / **`OK`**
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000001|APPROVED     |OK              |A|0.0850|000000150.00|000001725.42|000011875.42|000000494.81
  ```

---

#### Cenário 2 — `CUST000002` (Tier B Aprovado — Teste Crítico de `HALF_UP`)
- **Entrada:** `principal = 50000.00`, `termMonths = 36`, `creditScore = 700`, `annualIncome = 180000.00`
- **Validação (`2200`):** `50000.00 ∈ [1000, 500000]` ✓ | `36 ∈ [6, 360]` ✓ | `700 >= 500` ✓
- **Faixa de Risco (`2300`):** `650 <= 700 < 750` → **`B`**, `WS-ANNUAL-RATE = 0.1250`
- **Cálculo (`2400`):**
  1. `WS-FEE-AMOUNT` = `50000.00 * 0.0150` = `750.0000` → **`750.00`**
  2. `WS-FINANCED-AMOUNT` = `50000.00 + 750.00` = **`50750.00`**
  3. `WS-MONTHLY-RATE` = `0.1250 / 12` = `0.010416666...` → **`0.010417`** (`HALF_UP`, escala 6)
  4. `WS-TOTAL-INTEREST` = `50750.00 * 0.010417 * 36` = `19031.8590` → **`19031.86`** (`HALF_UP`, escala 2)
  5. `WS-TOTAL-PAYABLE` = `50750.00 + 19031.86` = **`69781.86`**
  6. `WS-MONTHLY-PAYMENT` = `69781.86 / 36` = **`1938.385`** (exato) → **`1938.39`** (`HALF_UP`, escala 2)
- **DTI (`2500`):**
  - `WS-MONTHLY-INCOME` = `180000.00 / 12` = **`15000.00`**
  - `WS-MAX-PAYMENT` = `15000.00 * 0.30` = **`4500.00`**
  - `1938.39 <= 4500.00` → **`APPROVED`** / **`OK`**
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000002|APPROVED     |OK              |B|0.1250|000000750.00|000019031.86|000069781.86|000001938.39
  ```

---

#### Cenário 3 — `CUST000003` (Tier C Aprovado)
- **Entrada:** `principal = 25000.00`, `termMonths = 48`, `creditScore = 550`, `annualIncome = 60000.00`
- **Validação (`2200`):** `25000.00 ∈ [1000, 500000]` ✓ | `48 ∈ [6, 360]` ✓ | `550 >= 500` ✓
- **Faixa de Risco (`2300`):** `500 <= 550 < 650` → **`C`**, `WS-ANNUAL-RATE = 0.1850`
- **Cálculo (`2400`):**
  1. `WS-FEE-AMOUNT` = `25000.00 * 0.0150` = `375.0000` → **`375.00`**
  2. `WS-FINANCED-AMOUNT` = `25000.00 + 375.00` = **`25375.00`**
  3. `WS-MONTHLY-RATE` = `0.1850 / 12` = `0.015416666...` → **`0.015417`** (`HALF_UP`, escala 6)
  4. `WS-TOTAL-INTEREST` = `25375.00 * 0.015417 * 48` = `18777.9060` → **`18777.91`** (`HALF_UP`, escala 2)
  5. `WS-TOTAL-PAYABLE` = `25375.00 + 18777.91` = **`44152.91`**
  6. `WS-MONTHLY-PAYMENT` = `44152.91 / 48` = `919.8522916...` → **`919.85`** (`HALF_UP`, escala 2)
- **DTI (`2500`):**
  - `WS-MONTHLY-INCOME` = `60000.00 / 12` = **`5000.00`**
  - `WS-MAX-PAYMENT` = `5000.00 * 0.30` = **`1500.00`**
  - `919.85 <= 1500.00` → **`APPROVED`** / **`OK`**
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000003|APPROVED     |OK              |C|0.1850|000000375.00|000018777.91|000044152.91|000000919.85
  ```

---

#### Cenário 4 — `CUST000004` (Revisão Manual por DTI > 30%)
- **Entrada:** `principal = 80000.00`, `termMonths = 12`, `creditScore = 760`, `annualIncome = 48000.00`
- **Validação (`2200`):** `80000.00 ∈ [1000, 500000]` ✓ | `12 ∈ [6, 360]` ✓ | `760 >= 500` ✓
- **Faixa de Risco (`2300`):** `760 >= 750` → **`A`**, `WS-ANNUAL-RATE = 0.0850`
- **Cálculo (`2400`):**
  1. `WS-FEE-AMOUNT` = `80000.00 * 0.0150` = `1200.0000` → **`1200.00`**
  2. `WS-FINANCED-AMOUNT` = `80000.00 + 1200.00` = **`81200.00`**
  3. `WS-MONTHLY-RATE` = `0.0850 / 12` = `0.007083333...` → **`0.007083`** (`HALF_UP`, escala 6)
  4. `WS-TOTAL-INTEREST` = `81200.00 * 0.007083 * 12` = `6901.6752` → **`6901.68`** (`HALF_UP`, escala 2)
  5. `WS-TOTAL-PAYABLE` = `81200.00 + 6901.68` = **`88101.68`**
  6. `WS-MONTHLY-PAYMENT` = `88101.68 / 12` = `7341.806666...` → **`7341.81`** (`HALF_UP`, escala 2)
- **DTI (`2500`):**
  - `WS-MONTHLY-INCOME` = `48000.00 / 12` = **`4000.00`**
  - `WS-MAX-PAYMENT` = `4000.00 * 0.30` = **`1200.00`**
  - `7341.81 > 1200.00` → **`MANUAL_REVIEW`** / **`HIGH_DTI_RATIO`**
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000004|MANUAL_REVIEW|HIGH_DTI_RATIO  |A|0.0850|000001200.00|000006901.68|000088101.68|000007341.81
  ```

---

#### Cenário 5 — `CUST000005` (Rejeitado — Valor Abaixo do Mínimo)
- **Entrada:** `principal = 500.00`, `termMonths = 12`, `creditScore = 800`, `annualIncome = 100000.00`
- **Validação (`2200`):** `500.00 < 1000.00` ✗ → `GO TO 2200-EXIT`
- **Resultado:** `status = REJECTED`, `reason = INVALID_AMOUNT`, `riskTier = -`, todos os valores numéricos = `0`
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000005|REJECTED     |INVALID_AMOUNT  |-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
  ```

---

#### Cenário 6 — `CUST000006` (Rejeitado — Prazo Abaixo do Mínimo)
- **Entrada:** `principal = 15000.00`, `termMonths = 3`, `creditScore = 750`, `annualIncome = 120000.00`
- **Validação (`2200`):** `15000.00 ∈ [1000, 500000]` ✓ | `3 < 6` ✗ → `GO TO 2200-EXIT`
- **Resultado:** `status = REJECTED`, `reason = INVALID_TERM`, `riskTier = -`, todos os valores numéricos = `0`
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000006|REJECTED     |INVALID_TERM    |-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
  ```

---

#### Cenário 7 — `CUST000007` (Rejeitado — Score Abaixo do Mínimo)
- **Entrada:** `principal = 15000.00`, `termMonths = 24`, `creditScore = 450`, `annualIncome = 120000.00`
- **Validação (`2200`):** `15000.00 ∈ [1000, 500000]` ✓ | `24 ∈ [6, 360]` ✓ | `450 < 500` ✗ → `GO TO 2200-EXIT`
- **Resultado:** `status = REJECTED`, `reason = LOW_CREDIT_SCORE`, `riskTier = -`, todos os valores numéricos = `0`
- **Linha `SYSOUT`:**
  ```text
  LOANRES|CUST000007|REJECTED     |LOW_CREDIT_SCORE|-|0.0000|000000000.00|000000000.00|000000000.00|000000000.00
  ```
