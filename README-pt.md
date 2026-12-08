# Modernização de COBOL (Mainframe MVS 3.8j) para Java 21 (Cloud Run API + Cloud Run Jobs) — Blueprint

> 🌐 **Idioma:** [English (padrão)](./README.md) | **Português (BR)**  
> 📝 **Artigos completos:** [Português (`Artigo.md`)](./Artigo.md) | [English (`Artigo-eng.md`)](./Artigo-eng.md)  
> 👤 **Autor:** Carlos Barbero — Google Developer Expert & Google Cloud Ambassador (App Modernization)

> Exemplo técnico completo e executável de modernização de sistemas bancários legados em **IBM OS/VS COBOL (ANSI-74)** rodando em um **emulador real de Mainframe IBM S/370 (Hercules + MVS 3.8j TK5)** para:
> 1. **API REST síncrona em Java 21 + Spring Boot 3** (`java-api/`), gerada com **Prompt + Antigravity Swarm** e pronta para **Google Cloud Run Services**.
> 2. **Processamento Batch Noturno (EOD) em Java 21** (`java-batch-job/`), migrado do job JCL `LOANBAT` para **Google Cloud Run Jobs**.
>
> Tudo orquestrado via **Docker Compose** e validado com **testes automatizados de paridade centavo a centavo** contra o compilador `IKFCBL00` real do mainframe.

---

## 1. Por que Modernizar Sistemas Legados COBOL/Mainframe?

A modernização do núcleo legado responde diretamente a quatro dores estruturais:

### 1.1 A Dor de Manter Sistemas Legados
- **Arquitetura monolítica e processamento batch:** Regras críticas ficam presas em janelas noturnas de JCL/JES2 ou telas verdes TN3270, dificultando integração em tempo real com aplicativos móveis, Pix, Open Finance e parceiros digitais.
- **Ciclos de mudança lentos e arriscados:** Alterar uma regra simples exige navegar por copybooks posicionais de 80 bytes, parágrafos acoplados por `GO TO` e `PERFORM ... THRU`, sem testes automatizados modernos nem pipelines CI/CD nativos.
- **Baixa observabilidade:** Diagnósticos dependem de spool JES2, dumps de memória e arquivos sequenciais, sem métricas estruturadas, tracing distribuído ou healthchecks HTTP.

### 1.2 Custo Elevado (TCO e Licenciamento)
- **Cobrança por MIPS / MSU:** O licenciamento de mainframe (hardware, z/OS, CICS, DB2, compiladores e ISVs) escala com picos de CPU. Consultas de canais digitais elevam drasticamente o custo mensal.
- **Infraestrutura proprietária:** Ambientes de homologação, testes de carga e Disaster Recovery (DR) têm custo fixo elevado e baixa elasticidade frente a containers serverless como **Cloud Run** (escala a zero quando ocioso).

### 1.3 Escassez Crítica de Mão de Obra
- **Risco demográfico ("conhecimento tribal"):** Especialistas em COBOL, JCL, CICS, VSAM e MVS/z/OS estão se aposentando em ritmo acelerado.
- **Dificuldade de sucessão:** Profissionais novos raramente seguem carreira em mainframe; migrar para **Java 21 + Spring Boot + Containers** abre acesso a um mercado global de talentos e manutenção assistida por agentes de IA.

### 1.4 Agilidade de Negócio (Time-to-Market)
- Expor o motor de crédito via **API REST (OpenAPI/Swagger)** e migrar o fechamento noturno para **Cloud Run Jobs** permite evoluir produtos em dias em vez de meses, mantendo **100% de fidelidade regulatória e financeira** comprovada por testes de paridade automatizados (*Strangler Fig Pattern*).

---

## 2. Desenhos de Arquitetura

### 2.1 Arquitetura Local — Laboratório de Paridade (Docker Compose)

No ambiente local, o `docker-compose.yml` executa lado a lado o **mainframe real emulado** e os **dois workloads Java 21 modernizados** (API REST + Batch Job), validados pela suíte `pytest`:

```mermaid
flowchart LR
    subgraph DockerCompose["Docker Compose (modernization-net)"]
        direction LR
        PT["parity-tests<br/>(Python / pytest)"]
        MF["mainframe-tk5<br/>(Hercules S/370 + MVS 3.8j TK5)"]
        API["loan-api<br/>(Java 21 + Spring Boot 3 REST)"]
        JOB["loan-batch-job<br/>(Java 21 Cloud Run Job local)"]
        VPRT[("Volume tk5-prt<br/>prt00e.txt")]
        VOUT[("Volume batch-output<br/>loans_eod_out.txt")]

        PT -- "1. Submete LOANCALC.jcl e LOANBAT.jcl<br/>TCP :3505 (Card Reader 3505)" --> MF
        MF -- "2. Compila IKFCBL00 + Executa<br/>Imprime SYSOUT=A (1403)" --> VPRT
        VPRT -- "3. Lê LOANRES| e BATCHSUM|" --> PT
        PT -- "4. POST /api/v1/loans/simulate/batch<br/>HTTP :8080 (JSON)" --> API
        API -- "5. Resposta JSON BigDecimal" --> PT
        JOB -- "6. Processa loans_eod.dat<br/>Grava LOANRES| + BATCHSUM|" --> VOUT
        VOUT -- "7. Compara totalizador EOD" --> PT
    end
```

### 2.2 Arquitetura Alvo no Google Cloud (Cloud Run Services + Cloud Run Jobs)

Na nuvem, o legado se desdobra em dois padrões serverless nativos do Google Cloud, eliminando MIPS/MSU e janelas rígidas de mainframe:

```mermaid
flowchart TB
    subgraph Legacy["Origem: Mainframe IBM (Antes)"]
        direction LR
        T3270["Terminais TN3270 / Canais"] --> CICS["COBOL Online / LOANCALC"]
        CA7["Agendador Noturno / JES2"] --> JCL["JCL LOANBAT.jcl"]
        JCL --> DASD[("Datasets DASD<br/>Cartões 80 bytes")]
    end

    subgraph GCP["Destino: Google Cloud Serverless (Depois)"]
        direction TB
        subgraph Online["Fluxo Síncrono (Tempo Real)"]
            CLI["App Mobile / Web / Parceiros"] --> LB["HTTPS / Cloud Run URL"]
            LB --> CRSVC["Cloud Run Service<br/>loan-api (Java 21 + Spring Boot 3)"]
            CRSVC --> LOG1["Cloud Logging & Monitoring"]
        end

        subgraph Batch["Fluxo Batch Noturno (EOD)"]
            SCHED["Cloud Scheduler<br/>(Cron: 0 2 * * *)"] -- "Dispara execução" --> CRJOB["Cloud Run Job<br/>loan-batch-job (Java 21)"]
            GCSIN[("Cloud Storage<br/>gs://bucket/input/")] -- "Volume GCS FUSE (/data)" --> CRJOB
            CRJOB -- "Grava resultado + BATCHSUM|" --> GCSOUT[("Cloud Storage<br/>gs://bucket/output/")]
            CRJOB --> LOG2["Cloud Logging"]
        end
    end

    CICS -. "Strangler Fig / API REST" .-> CRSVC
    JCL -. "Migração JCL -> Container Batch" .-> CRJOB
```

### 2.3 Fluxo de Modernização Assistida por IA (Antigravity Swarm)

```mermaid
flowchart LR
    USER["Engenheiro / Prompt /swarm"] --> COORD["@coordinator<br/>(Orquestrador Swarm)"]
    COBOL[("Legado Real<br/>LOANCALC.cbl + LOANCALC.jcl")]

    COORD -- "Brief 1: Análise e Especificação" --> W1["Worker: cobol-analyst"]
    COORD -- "Brief 2: Geração da API Java 21" --> W2["Worker: java-api-builder"]

    COBOL --> W1
    COBOL --> W2

    W1 --> SPEC["docs/COBOL_TO_JAVA_SPEC.md<br/>(Mapa PIC, escalas, bugs ANSI-74)"]
    W2 --> JAVA["java-api/src/<br/>(Spring Boot 3 + BigDecimal + JUnit 5)"]

    SPEC --> VERIFY["Docker Compose Parity Suite<br/>(Hercules MVS 3.8j vs Java 21)"]
    JAVA --> VERIFY
```

---

## 3. O Programa Legado COBOL e Como Executar no Mainframe (Hercules MVS 3.8j)

### 3.1 Regras de Negócio (`LOANCALC.cbl` e `LOANBAT.cbl`)
Os programas em [`mainframe/cobol/LOANCALC.cbl`](./mainframe/cobol/LOANCALC.cbl) e [`mainframe/cobol/LOANBAT.cbl`](./mainframe/cobol/LOANBAT.cbl) lêem registros posicionais de 80 bytes via `SYSIN`:
- **Validações (`2200-VALIDATE-AND-CALCULATE`):**
  - Principal fora de `[1.000,00 .. 500.000,00]` → `REJECTED` / `INVALID_AMOUNT`
  - Prazo fora de `[6 .. 360]` meses → `REJECTED` / `INVALID_TERM`
  - Score `< 500` → `REJECTED` / `LOW_CREDIT_SCORE`
- **Classificação de Risco (`2300-ASSIGN-RISK-TIER`):**
  - Score `>= 750` → Faixa `A` (`8,50% a.a.`) | `650..749` → Faixa `B` (`12,50% a.a.`) | `500..649` → Faixa `C` (`18,50% a.a.`)
- **Cálculo Financeiro em Ponto Fixo (`2400-COMPUTE-LOAN`):**
  - Tarifa de originação: `1,50%` sobre o principal (`ROUNDED`, 2 casas)
  - Taxa mensal: `taxa anual / 12` (`ROUNDED`, **6 casas decimais** — `PIC 9V9(06)`)
  - Juros totais: `(principal + tarifa) * taxa mensal * prazo` (`ROUNDED`, 2 casas)
  - Parcela mensal: `(principal + tarifa + juros) / prazo` (`ROUNDED`, 2 casas)
- **DTI (`2500-EVALUATE-DTI`):** Se `parcela > 30% da renda mensal` → `MANUAL_REVIEW` / `HIGH_DTI_RATIO`; senão → `APPROVED` / `OK`.
- **Fechamento Batch EOD (`LOANBAT.cbl` — `2800-ACCUMULATE-TOTALS` e `3000-WRITE-SUMMARY`):** Acumula contagem por status e soma de principal/total aprovado, imprimindo o trailer `BATCHSUM|<TOTAL>|<APPROVED>|<REVIEW>|<REJECTED>|<SUM_PRINCIPAL>|<SUM_PAYABLE>`.

### 3.2 Executando no Mainframe Emulado (Hercules TK5)

1. **Subir o mainframe no Docker:**
   ```bash
   docker compose up -d mainframe-tk5
   docker compose logs -f mainframe-tk5
   ```
   Aguarde `$HASP395 BSPSETPF ENDED` (~15 segundos).
2. **Interfaces do Mainframe:**
   - **Hercules Web Console:** [http://localhost:8038](http://localhost:8038)
   - **Terminal TN3270:** conecte `c3270` / `x3270` em `localhost:3270` (`HERC01` / `CUL8TR`).
3. **Submeter os Jobs JCL pelo Card Reader IBM 3505 (porta `3505`):**
   ```bash
   nc localhost 3505 < mainframe/jcl/LOANCALC.jcl
   nc localhost 3505 < mainframe/jcl/LOANBAT.jcl
   ```
4. **Consultar a saída real impressa pelo JES2 (`prt00e.txt`):**
   ```bash
   docker exec mainframe-tk5 grep -E "LOANRES\||BATCHSUM\|" /opt/tk5/prt/prt00e.txt
   ```

---

## 4. Prompt Utilizado no Antigravity Swarm (e Explicação)

Para converter o programa legado em API Java 21 sem tradução manual propensa a erros, utilizamos o **Antigravity Swarm** com dois agentes especializados operando em paralelo sobre o código COBOL real.

### 4.1 Prompt de Orquestração Utilizado

```text
/swarm Quero modernizar o programa legado mainframe/cobol/LOANCALC.cbl (e mainframe/jcl/LOANCALC.jcl)
para uma API REST em Java 21 + Spring Boot 3 em java-api/.

Crie dois workers em paralelo com escopos de arquivo separados:

1. cobol-analyst (escopo: docs/):
   - Leia mainframe/cobol/LOANCALC.cbl e mainframe/jcl/LOANCALC.jcl.
   - Crie docs/COBOL_TO_JAVA_SPEC.md em Português contendo:
     (a) Mapa completo de WORKING-STORAGE (layout posicional 80 bytes SYSIN, tipos PIC, escalas) e de-para Java/JSON;
     (b) De-para parágrafo a parágrafo (0000-MAIN até 2900-WRITE-OUTPUT);
     (c) Tabela exata de regras de negócio, faixas A/B/C, arredondamentos ROUNDED -> RoundingMode.HALF_UP;
     (d) Memória de cálculo passo a passo dos 7 cenários do GO.SYSIN.

2. java-api-builder (escopo: java-api/src/):
   - Baseie-se estritamente na lógica e precisão numérica do LOANCALC.cbl.
   - Gere LoanApiApplication, DTOs record com @Schema/@NotBlank/@NotNull, LoanCalculationService
     (BigDecimal + RoundingMode.HALF_UP, escala 6 na taxa mensal e 2 nos valores monetários),
     LoanSimulationController (POST /api/v1/loans/simulate e /simulate/batch),
     GlobalExceptionHandler (ProblemDetail RFC 7807 HTTP 400), application.yml (Actuator + Swagger)
     e testes unitários JUnit 5 cobrindo os 7 cenários do JCL e casos de borda.
   - Valide com `mvn -B clean test package`.
```

### 4.2 Por que esse Prompt Funciona tão Bem?

| Elemento do Prompt | Papel Técnico na Modernização |
| :--- | :--- |
| **Separação de papéis (`cobol-analyst` vs `java-api-builder`)** | O analista foca 100% em auditar semântica COBOL-74 e produzir documentação rastreável (`docs/COBOL_TO_JAVA_SPEC.md`), enquanto o builder foca em código Java idiomático e testes. |
| **Escopo de pastas disjunto (`docs/` vs `java-api/src/`)** | Permite execução paralela real sem conflito de escrita entre workers no mesmo workspace. |
| **Exigência explícita de escalas e `RoundingMode.HALF_UP`** | Impede o erro clássico de usar `double` ou `HALF_EVEN` (Banker's Rounding), que causam divergências de centavos em cálculos financeiros. |
| **Validação obrigatória (`mvn -B clean test package`)** | Garante que o worker só declare conclusão quando o código compila e passa em todos os testes unitários e `@WebMvcTest`. |

### 4.3 Achados Reais que o Swarm e o MVS 3.8j Pegaram
1. **Bug de literal `VALUE` no IBM OS/VS COBOL (`IKFCBL00`):** O `cobol-analyst` identificou que `PIC 9(09)V99 VALUE 00000100000.` sem ponto decimal é interpretado como `100000.00` em vez de `1000.00` — corrigido para `VALUE 1000.00.`.
2. **Escala intermediária obrigatória (6 casas):** Arredondar `WS-MONTHLY-RATE` para 6 casas antes de multiplicar pelo prazo evitou divergência de `$0.08` em `CUST000001`.
3. **`HALF_UP` obrigatório:** Em `CUST000002`, `69781.86 / 36 = 1938.385 → 1938.39`; `HALF_EVEN` geraria `1938.38`.
4. **COBOL-74 `PERFORM ... THRU ...-EXIT`:** A execução real no Hercules detectou que `GO TO 2200-EXIT` requer `PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.` para retornar corretamente ao loop em registros rejeitados.

---

## 5. Executando Tudo Localmente no Docker Compose (API + Batch Job + Paridade)

```bash
docker compose build
docker compose run --rm parity-tests
docker compose down
```

> **Dica (macOS / proxy TLS no BuildKit):** Se ocorrer erro de certificado TLS em `auth.docker.io`, faça pull das imagens base e desative o BuildKit:
> ```bash
> docker pull praths/mvs-tk5:latest
> docker pull maven:3.9.9-eclipse-temurin-21
> docker pull eclipse-temurin:21-jre-jammy
> docker pull python:3.12-slim
> DOCKER_BUILDKIT=0 COMPOSE_DOCKER_CLI_BUILD=0 docker compose build
> docker compose run --rm parity-tests
> docker compose down
> ```

### 5.1 Resultados Validados (COBOL MVS 3.8j vs Java 21)

- **API REST (`LOANCALC.jcl` vs `loan-api`):** 7/7 cenários 100% idênticos:

| Cliente | Status | Motivo | Tier | Taxa Anual | Tarifa | Juros | Total a Pagar | Parcela |
| :--- | :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `CUST000001` | `APPROVED` | `OK` | `A` | `0.0850` | `150.00` | `1725.42` | `11875.42` | `494.81` |
| `CUST000002` | `APPROVED` | `OK` | `B` | `0.1250` | `750.00` | `19031.86` | `69781.86` | `1938.39` |
| `CUST000003` | `APPROVED` | `OK` | `C` | `0.1850` | `375.00` | `18777.91` | `44152.91` | `919.85` |
| `CUST000004` | `MANUAL_REVIEW` | `HIGH_DTI_RATIO` | `A` | `0.0850` | `1200.00` | `6901.68` | `88101.68` | `7341.81` |
| `CUST000005` | `REJECTED` | `INVALID_AMOUNT` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| `CUST000006` | `REJECTED` | `INVALID_TERM` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |
| `CUST000007` | `REJECTED` | `LOW_CREDIT_SCORE` | `-` | `0.0000` | `0.00` | `0.00` | `0.00` | `0.00` |

- **Batch Noturno EOD (`LOANBAT.jcl` vs `loan-batch-job`):** Trailer `BATCHSUM|` 100% idêntico:
  ```text
  BATCHSUM|00007|00003|00001|00003|00000085000.00|00000125810.19
  ```

### 5.2 Testar a API Localmente via `curl` e Swagger UI

```bash
docker compose up -d mainframe-tk5 loan-api
curl -s -X POST http://localhost:8081/api/v1/loans/simulate \
  -H "Content-Type: application/json" \
  -d '{"customerId":"CUST000001","principal":10000.00,"termMonths":24,"creditScore":780,"annualIncome":120000.00}' \
  | python3 -m json.tool
```
- Swagger UI: [http://localhost:8081/swagger-ui.html](http://localhost:8081/swagger-ui.html)
- Actuator Health: [http://localhost:8081/actuator/health](http://localhost:8081/actuator/health)

---

## 6. Como Subir no Google Cloud Run (API REST + Batch Job)

### 6.1 Pré-requisitos no Google Cloud

Defina seu projeto e habilite as APIs necessárias (em projetos padrão com billing ativo):

```bash
export PROJECT_ID="seu-projeto-gcp"
export REGION="us-east1"

gcloud services enable \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  cloudscheduler.googleapis.com \
  --project="${PROJECT_ID}" \
  --quiet
```

### 6.2 Subindo a API Java (`loan-api`) no Cloud Run Service

O comando abaixo compila o `java-api/Dockerfile` via Cloud Build, publica a imagem no Artifact Registry e cria o serviço serverless **Cloud Run** com escala automática (incluindo escala a zero):

```bash
# Deploy público (para demos / Swagger aberto):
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

> **Produção / API interna:** Troque `--allow-unauthenticated` por `--no-allow-unauthenticated` para exigir IAM (`roles/run.invoker`) em todas as chamadas.

Obter a URL gerada e testar em produção:

```bash
SERVICE_URL=$(gcloud run services describe loan-api \
  --project="${PROJECT_ID}" \
  --region="${REGION}" \
  --format="value(status.url)" \
  --quiet)

curl -s -X POST "${SERVICE_URL}/api/v1/loans/simulate" \
  -H "Content-Type: application/json" \
  -d '{"customerId":"CUST000001","principal":10000.00,"termMonths":24,"creditScore":780,"annualIncome":120000.00}'
```

### 6.3 Migrando o Batch COBOL (`LOANBAT.jcl`) para Cloud Run Jobs

Enquanto o **Cloud Run Service** substitui transações online (CICS / APIs), o **Cloud Run Jobs** substitui diretamente **Jobs Batch JCL/JES2** que executam até terminar (`exit code 0`), com suporte nativo a retries, paralelismo (`--tasks`), timeout longo e montagem de **Cloud Storage** como sistema de arquivos (`GCS FUSE`):

| Conceito no Mainframe (MVS / z/OS) | Equivalente no Google Cloud |
| :--- | :--- |
| Job JCL (`//LOANBAT JOB`) + JES2 | **Cloud Run Job** (`loan-batch-job`) |
| Dataset DASD (`GO.SYSIN` / `OUTFILE`) | **Cloud Storage Bucket** montado via volume (`--add-volume`, `--add-volume-mount`) |
| Impressora / `SYSOUT=A` (`prt00e.txt`) | **Cloud Logging** (`stdout`) + arquivo de saída no Cloud Storage |
| Agendador (Control-M / CA-7 / TWS) | **Cloud Scheduler** disparando a API de execução do Cloud Run Job |
| `COND=` / Restart de Step | `--max-retries` + `--task-timeout` + exit codes |

#### Passo 1 — Criar bucket no Cloud Storage e enviar o arquivo de lote (`loans_eod.dat`)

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

#### Passo 2 — Fazer Deploy do Cloud Run Job (`loan-batch-job`)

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
```

#### Passo 3 — Executar o Job Sob Demanda e Conferir a Saída no Cloud Storage

```bash
gcloud run jobs execute loan-batch-job \
  --project="${PROJECT_ID}" \
  --region="${REGION}" \
  --wait \
  --quiet

gcloud storage cat "gs://${BUCKET_NAME}/output/loans_eod_out.txt" \
  --project="${PROJECT_ID}"
```

#### Passo 4 — Agendar Execução Noturna (Substituindo Janela Batch JCL com Cloud Scheduler)

```bash
# Substitua SA_EMAIL por uma Service Account com permissao roles/run.invoker no job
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

- **`mainframe`**: [`./mainframe/README.md`](./mainframe/README.md) — Programas legados COBOL-74 (`LOANCALC.cbl` e `LOANBAT.cbl`), jobs JCL MVS 3.8j (`LOANCALC.jcl` e `LOANBAT.jcl`) e cliente Python (`submit_jcl.py`) para submissão via porta `3505` e leitura da impressora `prt00e.txt`.
- **`java-api`**: [`./java-api/README.md`](./java-api/README.md) — API REST modernizada em Java 21 + Spring Boot 3.4.3 gerada pelo Antigravity Swarm e pronta para **Cloud Run Services**.
- **`java-batch-job`**: [`./java-batch-job/README.md`](./java-batch-job/README.md) — Job batch noturno (EOD) em Java 21 (`web-application-type: none`) migrado de `LOANBAT.cbl` e pronto para **Cloud Run Jobs**.
- **`docs`**: [`./docs/COBOL_TO_JAVA_SPEC.md`](./docs/COBOL_TO_JAVA_SPEC.md) — Especificação formal de modernização gerada pelo worker `cobol-analyst`.
- **`tests`**: [`./tests/test_parity.py`](./tests/test_parity.py) — Suíte de testes de paridade ponta a ponta (`pytest`) validando tanto a API REST quanto o Cloud Run Job contra o MVS 3.8j real.

## Global Invariants

- **Paridade Aritmética Estrita:** `java-api` e `java-batch-job` devem preservar exatamente as escalas (`6` casas na taxa mensal, `2` casas monetárias) e `RoundingMode.HALF_UP` dos programas COBOL `LOANCALC.cbl` e `LOANBAT.cbl`.
- **Sincronia COBOL/JCL:** Os fontes embutidos em `mainframe/jcl/LOANCALC.jcl` e `mainframe/jcl/LOANBAT.jcl` devem permanecer idênticos a `mainframe/cobol/LOANCALC.cbl` e `mainframe/cobol/LOANBAT.cbl`.
- **Contrato de Massa de Teste:** Os 7 registros em `GO.SYSIN` dos JCLs, em `java-batch-job/sample-data/loans_eod.dat` e em `tests/test_parity.py` devem permanecer sincronizados.

## Global Side Effects

- **`docker-compose.yml`**: Cria a rede `modernization-net`, os volumes `tk5-prt`, `tk5-log`, `tk5-dasd-usr` e `batch-output`, e expõe as portas `3270`, `8038`, `3505` e `${LOAN_API_PORT:-8081}`.

## System Verification

- Run: `docker compose up --build --abort-on-container-exit --exit-code-from parity-tests`
