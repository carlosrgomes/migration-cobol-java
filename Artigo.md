# Engenharia Agêntica na Prática: como acelerar a migração de Mainframe COBOL para Java 21 no Google Cloud Run com paridade centavo a centavo

*Por **Carlos Barbero** — Google Developer Expert & Google Cloud Ambassador (App Modernization)*

Quem trabalha em bancos, seguradoras ou grandes redes varejistas conhece bem o dilema dos sistemas legados. Boa parte das regras de crédito, faturamento e fechamento contábil ainda roda em programas COBOL escritos há décadas dentro de mainframes IBM. Esses sistemas funcionam e raramente caem, mas mantê-los fica mais caro e mais lento a cada ano.

O custo de licenciamento sobe conforme o consumo de MIPS e MSU em horários de pico. Quando um banco libera um aplicativo novo ou se integra ao Open Finance, o volume de consultas dispara e a fatura do mainframe acompanha esse salto. No mesmo ritmo, a geração de engenheiros que domina COBOL, JCL, JES2 e VSAM está se aposentando. Contratar substitutos leva meses, e boa parte das regras de negócio vive na cabeça de poucas pessoas. Quando um time precisa ajustar uma fórmula de juros ou expor um simulador de empréstimo em tempo real, esbarra em arquivos posicionais de 80 bytes, telas TN3270 e janelas batch noturnas.

Neste artigo, mostramos um laboratório técnico completo — com todo o código-fonte disponível em [github.com/carlosrgomes/migration-cobol-java](https://github.com/carlosrgomes/migration-cobol-java) — que qualquer engenheiro pode rodar na própria máquina com Docker Compose. Em vez de simular COBOL de forma superficial, subimos um emulador real de mainframe IBM S/370 (Hercules com MVS 3.8j TK5), compilamos dois programas COBOL-74 reais no compilador `IKFCBL00` e usamos o Antigravity Swarm para gerar a versão modernizada em Java 21 + Spring Boot 3. O motor online vira uma API REST pronta para o Cloud Run, o fechamento noturno vira um Cloud Run Job e uma suíte automatizada em Python prova que os resultados batem centavo por centavo.

---

## A arquitetura da modernização: do S/370 ao Google Cloud Serverless

Um erro comum em projetos de modernização é tentar colocar todo o legado dentro de APIs HTTP. No mainframe existem dois padrões bem distintos de execução: consultas síncronas (que respondem a canais em tempo real) e rotinas batch noturnas (que processam lotes inteiros de arquivos e encerram ao terminar).

No Google Cloud, cada padrão tem um destino natural e serverless, que escala a zero quando não há demanda:

![Arquitetura de modernização do Mainframe IBM para Google Cloud Serverless](./docs/images/arquitetura-modernizacao-gcp.png)

O programa online (`LOANCALC.cbl`) é exposto como um **Cloud Run Service** em Java 21 (`loan-api`), recebendo chamadas JSON de aplicativos móveis, portais web e parceiros. Já o fechamento noturno (`LOANBAT.jcl`), que antes dependia de JCL, JES2 e datasets em disco DASD, migra para um **Cloud Run Job** (`loan-batch-job`). O Cloud Scheduler substitui o agendador tradicional, o Cloud Storage montado via GCS FUSE substitui os datasets de entrada e saída, e o Cloud Logging passa a concentrar os logs que antes iam para a impressora `SYSOUT`.

---

## O que o programa legado COBOL realmente faz

Para testar a migração em um cenário financeiro realista, criamos dois programas escritos em IBM OS/VS COBOL (padrão ANSI-74), compatíveis com o compilador real do MVS 3.8j:

- `LOANCALC.cbl`: motor de simulação e aprovação de empréstimos.
- `LOANBAT.cbl`: job de fechamento noturno (End-of-Day) que executa o mesmo cálculo para um lote inteiro e emite um registro de consolidação (`BATCHSUM|`) com totais de contratos aprovados, enviados para revisão manual, rejeitados e volume financeiro.

Ambos leem cartões posicionais de 80 bytes pela entrada padrão `SYSIN`, exatamente como arquivos sequenciais antigos de mainframe. Cada linha carrega cinco campos colados, sem separador e sem ponto decimal gravado no arquivo:

| Posição | Campo COBOL | Cláusula PIC | Significado | Exemplo |
| :--- | :--- | :--- | :--- | :--- |
| 1 a 10 | `IN-CUSTOMER-ID` | `PIC X(10)` | Identificador do cliente | `CUST000001` |
| 11 a 21 | `IN-PRINCIPAL` | `PIC 9(09)V99` | Valor solicitado (2 casas implícitas) | `00001000000` (`10000.00`) |
| 22 a 24 | `IN-TERM-MONTHS` | `PIC 9(03)` | Prazo em meses | `024` (`24` meses) |
| 25 a 27 | `IN-CREDIT-SCORE` | `PIC 9(03)` | Score de crédito (0 a 999) | `780` |
| 28 a 38 | `IN-ANNUAL-INCOME` | `PIC 9(09)V99` | Renda anual bruta | `00012000000` (`120000.00`) |
| 39 a 80 | `IN-FILLER` | `PIC X(42)` | Preenchimento até 80 bytes | espaços |

Ao ler cada registro, o programa executa quatro etapas sequenciais:

1. **Validação de elegibilidade (`2200-VALIDATE-AND-CALCULATE`):** se o principal for menor que `1.000,00` ou maior que `500.000,00`, rejeita com `INVALID_AMOUNT`. Se o prazo ficar fora de `6` a `360` meses, rejeita com `INVALID_TERM`. Se o score for menor que `500`, rejeita com `LOW_CREDIT_SCORE`. Em qualquer rejeição, os valores monetários saem zerados.
2. **Classificação de risco (`2300-ASSIGN-RISK-TIER`):** clientes com score a partir de `750` caem na faixa `A` (juros de `8,50%` ao ano); entre `650` e `749`, faixa `B` (`12,50%` ao ano); entre `500` e `649`, faixa `C` (`18,50%` ao ano).
3. **Cálculo em ponto fixo (`2400-COMPUTE-LOAN`):** aplica `1,50%` de tarifa de originação sobre o principal, soma a tarifa ao valor financiado, divide a taxa anual por 12 mantendo exatamente **6 casas decimais** (`PIC 9V9(06)`), calcula os juros totais sobre o prazo e obtém a parcela mensal. Cada etapa usa a cláusula `ROUNDED`.
4. **Regra de comprometimento de renda (`2500-EVALUATE-DTI`):** divide a renda anual por 12 e calcula o teto de `30%`. Se a parcela mensal ultrapassar esse teto, o pedido vai para `MANUAL_REVIEW` com motivo `HIGH_DTI_RATIO`; caso contrário, sai como `APPROVED` (`OK`).

### Diagrama de sequência e funcionamento interno dos programas COBOL

O diagrama abaixo mostra a ordem exata de chamadas dentro do mainframe, do momento em que o cartão de 80 bytes entra pelo `SYSIN` até a gravação da linha final na impressora `prt00e.txt`:

![Diagrama de sequência do fluxo COBOL no Mainframe (LOANCALC e LOANBAT)](./docs/images/sequencia-cobol-mainframe.png)

Vale entender o papel de cada um dos dois programas legados passo a passo:

**O que faz o `LOANCALC.cbl` (e o job `LOANCALC.jcl`):** o controle começa em `0000-MAIN`, que imprime o marcador `LOANCALC-START`, faz a primeira leitura via `1000-READ-INPUT` e entra no laço `PERFORM 2000-PROCESS-RECORD UNTIL END-OF-INPUT`. Esse laço continua rodando até ler um cartão com `EOF` ou espaços no campo `IN-CUSTOMER-ID`. Antes de calcular qualquer coisa, o parágrafo `2100-RESET-WORK-FIELDS` zera manualmente todas as variáveis da `WORKING-STORAGE`. No COBOL não existe escopo local de função como em Java; se um desenvolvedor esquecer de limpar `WS-FEE-AMOUNT` ou `WS-TOTAL-PAYABLE` entre um cliente e outro, o registro rejeitado seguinte herda valores do cliente anterior. Depois da limpeza, `2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT` checa os limites de valor, prazo e score; se algo falhar, grava `REJECTED` e salta direto para `2200-EXIT`. Se o pedido for elegível, chama `2300-ASSIGN-RISK-TIER`, `2400-COMPUTE-LOAN` e `2500-EVALUATE-DTI`. Ao final da iteração, `2900-WRITE-OUTPUT` move os valores para campos editados com ponto decimal explícito (`PIC 9(09).99`) e imprime a linha `LOANRES|...` no `SYSOUT`. No JCL, a procedure `COBUCLG` automatiza três passos seguidos no MVS 3.8j: compila o fonte com o `IKFCBL00`, gera o módulo executável no Linkage Editor (`IEWL`) e roda o binário (`GO`) alimentando-o com os cartões de `GO.SYSIN`.

**O que muda no `LOANBAT.cbl` (e no job `LOANBAT.jcl`):** o programa de fechamento noturno herda toda a mecânica de cálculo do `LOANCALC`, mas adiciona a estrutura `WS-TOTALS` e dois parágrafos extras voltados para conciliação contábil. A cada cartão lido, `2000-PROCESS-RECORD` soma 1 em `WS-TOT-RECORDS` e chama `2800-ACCUMULATE-TOTALS` logo após a decisão de crédito. Se o status for `APPROVED`, o programa incrementa `WS-TOT-APPROVED` e acumula `IN-PRINCIPAL` em `WS-SUM-PRINCIPAL` e `WS-TOTAL-PAYABLE` em `WS-SUM-PAYABLE`. Contratos em `MANUAL_REVIEW` ou `REJECTED` entram apenas nos respectivos contadores (`WS-TOT-REVIEW` e `WS-TOT-REJECTED`), sem contaminar o volume financeiro aprovado. Quando o laço termina no cartão `EOF`, `3000-WRITE-SUMMARY` imprime uma única linha trailer no formato `BATCHSUM|<TOTAL>|<APPROVED>|<REVIEW>|<REJECTED>|<SUM_PRINCIPAL>|<SUM_PAYABLE>` antes de encerrar com `STOP RUN`.

Veja o núcleo do cálculo no arquivo `mainframe/cobol/LOANCALC.cbl`:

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

No mainframe, o código não roda sozinho: ele precisa de um job JCL (`mainframe/jcl/LOANCALC.jcl`) que aciona a procedure catalogada `COBUCLG` (compilar, link-editar e executar) e entrega os 7 cartões de teste em `GO.SYSIN`:

```jcl
//LOANCALC JOB (ACCT),'LOAN SIMULATOR',
//             CLASS=A,MSGCLASS=A,MSGLEVEL=(1,1),
//             USER=HERC01,PASSWORD=CUL8TR
//STEP1    EXEC COBUCLG,PARM.COB='LOAD,NODECK'
//COB.SYSIN DD *
       ... (codigo fonte LOANCALC.cbl) ...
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

Quando subimos o container `praths/mvs-tk5` no Docker Compose, o emulador Hercules faz o IPL do MVS 3.8j em cerca de 15 segundos, abre a porta `3270` para terminais TN3270, a porta `3505` para o leitor de cartões virtual IBM 3505 e o console web na porta `8038`:

![Console Web do Hercules mostrando o MVS 3.8j em execução no Docker Compose](./docs/images/print-hercules-console.png)

Ao enviar o JCL via socket TCP (`nc localhost 3505 < mainframe/jcl/LOANCALC.jcl`), o JES2 compila e executa o programa no hardware S/370 emulado e imprime a saída na impressora virtual IBM 1403 (`prt00e.txt`):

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

## Gerando a API Java 21 com Antigravity Swarm e boas práticas de Orientação a Objetos

Reescrever COBOL manualmente costuma gerar dois problemas opostos: ou o desenvolvedor traduz o código de forma literal e acaba escrevendo "COBOL com sintaxe Java" (uma classe única cheia de `if` aninhados e variáveis mutáveis), ou reescreve livremente e introduz diferenças de arredondamento que quebram auditorias financeiras.

Para evitar ambos os extremos, usamos o **Antigravity Swarm** (`/swarm`) com dois agentes especialistas trabalhando em paralelo sobre o código-fonte legado real:

![Fluxo do Antigravity Swarm para modernização COBOL para Java 21](./docs/images/fluxo-antigravity-swarm.png)

O segredo de um bom resultado está na clareza do prompt. Repare que o prompt abaixo separa responsabilidades entre agentes, isola as pastas onde cada um pode escrever e cobra explicitamente boas práticas de Orientação a Objetos (SOLID, imutabilidade, encapsulamento, separação de camadas e injeção de dependência via construtor):

```text
/swarm Quero modernizar o programa legado mainframe/cobol/LOANCALC.cbl (e mainframe/jcl/LOANCALC.jcl)
para uma API REST em Java 21 + Spring Boot 3 em java-api/.

Crie dois workers em paralelo com escopos de arquivo separados:

1. cobol-analyst (escopo exclusivo: docs/):
   - Leia mainframe/cobol/LOANCALC.cbl e mainframe/jcl/LOANCALC.jcl.
   - Gere docs/COBOL_TO_JAVA_SPEC.md em Português contendo:
     (a) Mapa completo de WORKING-STORAGE (layout posicional 80 bytes SYSIN, tipos PIC, escalas) e de-para Java/JSON;
     (b) De-para parágrafo a parágrafo (0000-MAIN até 2900-WRITE-OUTPUT);
     (c) Regras de negócio, faixas A/B/C e arredondamentos ROUNDED -> RoundingMode.HALF_UP;
     (d) Memória de cálculo passo a passo dos 7 cenários do GO.SYSIN.

2. java-api-builder (escopo exclusivo: java-api/src/):
   - Baseie-se estritamente na lógica e precisão numérica do LOANCALC.cbl.
   - Aplique boas práticas de Orientação a Objetos e arquitetura limpa:
     * Separação clara de responsabilidades (SRP): controller apenas para contrato HTTP,
       service focado em regras de domínio, exception handler centralizado (RFC 7807 ProblemDetail);
     * Objetos imutáveis com Java 21 `record` (DTOs e Value Objects internos como RiskAssignment);
     * Injeção de dependência exclusivamente via construtor (sem field injection);
     * Aritmética financeira 100% com BigDecimal e RoundingMode.HALF_UP, preservando
       escala 6 na taxa mensal e escala 2 nos valores monetários (nunca usar double/float);
     * Sem código procedural gigante: extraia métodos coesos de domínio para validação,
       classificação de risco, cálculo financeiro e avaliação de DTI.
   - Exponha POST /api/v1/loans/simulate e POST /api/v1/loans/simulate/batch com
     documentação OpenAPI/Swagger (/swagger-ui.html) e Actuator (/actuator/health).
   - Escreva testes unitários JUnit 5 cobrindo os 7 cenários do JCL e casos de borda,
     além de @WebMvcTest para os endpoints e erros HTTP 400.
   - Valide tudo com `mvn -B clean test package`.
```

### Por que cada decisão do prompt faz diferença

Dividir o trabalho entre `cobol-analyst` e `java-api-builder` impede que o agente de código tome atalhos na leitura do legado. Enquanto o analista audita cada cláusula `PIC` e monta a memória de cálculo dos 7 cenários em `docs/COBOL_TO_JAVA_SPEC.md`, o engenheiro Java foca na modelagem orientada a objetos e nos testes automatizados.

Cobrar explicitamente princípios de Orientação a Objetos no prompt evita o antipadrão de "COBOL traduzido". Em vez de uma classe com 30 campos mutáveis imitando a `WORKING-STORAGE`, o Java gerado usa `record` imutável para os contratos de entrada e saída (`LoanSimulationRequest` e `LoanSimulationResponse`), um Value Object privado `RiskAssignment(String tier, BigDecimal annualRate)` para encapsular o par faixa/taxa, injeção de dependência via construtor no controller e um `GlobalExceptionHandler` devolvendo `ProblemDetail` (RFC 7807) em falhas de validação.

Abaixo está o núcleo de `java-api/src/main/java/com/modernization/loan/service/LoanCalculationService.java` gerado pelo worker:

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

A API sobe documentada com OpenAPI 3.1 e Swagger UI em `http://localhost:8081/swagger-ui.html`, pronta para ser testada direto no navegador:

![Swagger UI da Loan Calculation API em Java 21 + Spring Boot 3](./docs/images/print-swagger-api.png)

### Diagrama de sequência e papel de cada componente Java 21

Para visualizar como as duas aplicações modernizadas operam em tempo de execução, o diagrama abaixo detalha tanto o fluxo síncrono da API no Cloud Run quanto o ciclo completo do fechamento noturno no Cloud Run Jobs:

![Diagrama de sequência da API REST no Cloud Run e do Batch Noturno no Cloud Run Jobs](./docs/images/sequencia-java-api-batch.png)

Cada classe da nova base tem uma responsabilidade bem recortada:

**Como funciona a `java-api` (Cloud Run Service):** toda requisição HTTP entra pelo `LoanSimulationController`, que expõe dois endpoints: `POST /api/v1/loans/simulate` para simulações unitárias e `POST /api/v1/loans/simulate/batch` para lotes JSON. Antes de acionar qualquer regra financeira, o Spring valida o payload de entrada contra os registros imutáveis `LoanSimulationRequest` (`@NotBlank` e `@NotNull`). Se o JSON vier quebrado ou faltando um campo obrigatório, o `GlobalExceptionHandler` intercepta a exceção e devolve HTTP 400 no formato padronizado `ProblemDetail` (RFC 7807), com o mapa de campos inválidos. Passada a camada HTTP, o controller delega para o `LoanCalculationService.simulate()`. Repare na distinção que mantém a semântica do motor de crédito: um cliente com score `450` ou valor abaixo de `1.000,00` não recebe erro HTTP 400, e sim HTTP 200 com `status: "REJECTED"` e `reason: "LOW_CREDIT_SCORE"`, exatamente como o mainframe fazia. O endpoint de lote (`simulateBatch`) apenas itera sobre a lista chamando o mesmo `simulate()`, sem duplicar nenhuma fórmula.

**Como funciona o `java-batch-job` (Cloud Run Jobs):** a classe `LoanBatchJobApplication` sobe o Spring Boot com `spring.main.web-application-type: none`, ou seja, sem Tomcat e sem porta aberta. Como ela implementa `CommandLineRunner`, assim que o container inicia o método `run()` lê as variáveis de ambiente `BATCH_INPUT_FILE`, `BATCH_OUTPUT_FILE`, `CLOUD_RUN_TASK_INDEX` e `CLOUD_RUN_TASK_COUNT` (injetadas automaticamente pelo Cloud Run Jobs) e chama `LoanBatchProcessor.processFile()`. O processador lê linha por linha o arquivo posicional de 80 bytes diretamente do bucket montado em `/data` (GCS FUSE). Para recuperar as duas casas decimais implícitas do formato `PIC 9(09)V99` do mainframe, o método auxiliar `parseImpliedDecimal()` converte os dígitos em `BigDecimal` e divide por `100` com `RoundingMode.HALF_UP`. Ao final do arquivo, o processador grava as linhas `LOANRES|` seguidas do trailer `BATCHSUM|` no arquivo de saída, registra o resumo no `stdout` (Cloud Logging) e encerra a JVM com `SpringApplication.exit` retornando código `0` para o orquestrador do Cloud Run Jobs.

### Quatro armadilhas reais de COBOL que só apareceram na prática

Rodar o compilador `IKFCBL00` real no Hercules MVS 3.8j junto com a análise do `cobol-analyst` trouxe à tona quatro detalhes que normalmente passam batido em provas de conceito sem mainframe:

1. **Literais `VALUE` sem ponto decimal no IBM OS/VS COBOL:** o `cobol-analyst` percebeu que `C-MIN-PRINCIPAL PIC 9(09)V99 VALUE 00000100000.` é interpretado pelo `IKFCBL00` como `100000.00` (e não `1000.00`), porque literais `VALUE` se alinham pelo ponto decimal explícito. Corrigimos para `VALUE 1000.00.`.
2. **Escala intermediária de 6 casas na taxa mensal:** se o Java mantivesse precisão livre na divisão `0.0850 / 12` em vez de arredondar para 6 casas (`0.007083`), o cliente `CUST000001` teria juros de `1725.50` em vez de `1725.42` — uma diferença de 8 centavos.
3. **`HALF_UP` contra `HALF_EVEN`:** para o cliente `CUST000002`, a parcela exata é `69781.86 / 36 = 1938.385`. O `ROUNDED` do COBOL sempre sobe o `5`, produzindo `1938.39`. Se o Java usasse arredondamento bancário (`HALF_EVEN`), devolveria `1938.38`.
4. **`PERFORM ... THRU ...-EXIT` no COBOL-74:** na primeira execução no MVS 3.8j, um `GO TO 2200-EXIT` dentro de um parágrafo chamado sem `THRU 2200-EXIT` pulou fora do escopo do `PERFORM` e encerrou o lote no primeiro registro rejeitado. Ajustar a chamada para `PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.` resolveu imediatamente.

---

## Migrando o Batch Noturno (`LOANBAT`) para Cloud Run Jobs

Nem todo programa COBOL deve virar um endpoint HTTP. No nosso exemplo, o job noturno `LOANBAT.jcl` lê um lote de fechamento diário, calcula todos os contratos e grava o consolidado `BATCHSUM|`.

No módulo `java-batch-job/`, configuramos o Spring Boot com `spring.main.web-application-type: none`. O container não abre porta HTTP: ele executa o `CommandLineRunner`, processa o arquivo posicional de 80 bytes (`BATCH_INPUT_FILE`), grava a saída (`BATCH_OUTPUT_FILE`), imprime o resumo no `stdout` (que vai para o Cloud Logging) e encerra com código `0`.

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

## Provando a paridade no Docker Compose (10/10 testes aprovados)

A confiança para desligar um programa COBOL em produção vem de testes automatizados de paridade. No nosso `docker-compose.yml`, um único comando sobe o mainframe MVS 3.8j, a API Java 21, o Batch Job Java 21 e o container `parity-tests`:

```bash
docker compose build
docker compose run --rm parity-tests
docker compose down
```

O `pytest` submete `LOANCALC.jcl` e `LOANBAT.jcl` na porta `3505` do Hercules, lê a impressão real do JES2 em `prt00e.txt` e compara campo a campo com a API REST e com o arquivo gerado pelo Cloud Run Job local. Os 10 testes passam em cerca de 12 segundos:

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

## Publicando no Google Cloud Run e Cloud Run Jobs

Com a paridade comprovada localmente, levar os dois containers para o Google Cloud exige poucos comandos `gcloud`.

### 1. Deploy da API Java (`loan-api`) no Cloud Run Service

```bash
export PROJECT_ID="seu-projeto-gcp"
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

Para APIs internas ou sujeitas a autenticação IAM, basta trocar `--allow-unauthenticated` por `--no-allow-unauthenticated`.

### 2. Deploy e agendamento do Batch Noturno (`loan-batch-job`) no Cloud Run Jobs

Primeiro, criamos um bucket no Cloud Storage e subimos o arquivo de lote de 80 bytes:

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

Depois, publicamos o Cloud Run Job montando o bucket diretamente em `/data` via GCS FUSE e executamos sob demanda:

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

Para substituir o agendador noturno do mainframe, criamos um gatilho diário às 02:00 no Cloud Scheduler:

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

## Próximos passos

Sair do COBOL não precisa ser um projeto de anos com risco de "big bang". Começar isolando um domínio bem delimitado — como um motor de cálculo de crédito ou uma rotina de fechamento —, gerar o código orientado a objetos com agentes especializados e validar cada centavo contra o próprio compilador legado reduz drasticamente o risco técnico e cria uma base reutilizável para os módulos seguintes.

Todo o código deste laboratório (`mainframe/`, `java-api/`, `java-batch-job/`, `tests/` e `docker-compose.yml`) está disponível no repositório [https://github.com/carlosrgomes/migration-cobol-java](https://github.com/carlosrgomes/migration-cobol-java), pronto para ser clonado e executado localmente:

```bash
git clone https://github.com/carlosrgomes/migration-cobol-java.git
cd migration-cobol-java
docker compose build
docker compose run --rm parity-tests
```

A partir daqui, você pode experimentar evoluir o serviço adicionando persistência no Cloud SQL ou AlloyDB, habilitar paralelismo com `--tasks` no Cloud Run Jobs para lotes de milhões de linhas, ou usar o mesmo padrão de prompt no Antigravity Swarm para modernizar o próximo programa do seu portfólio.
