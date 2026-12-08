# mainframe

## Overview

Pacote legado que contém o programa bancário **COBOL-74** (`LOANCALC.cbl`), o job **JCL** de compilação/link-edição/execução (`LOANCALC.jcl`) para o ambiente **IBM OS/VS2 MVS 3.8j (Hercules TK5)** e o utilitário Python (`submit_jcl.py`) responsável por submeter jobs via leitor de cartões TCP **IBM 3505** (porta `3505`) e coletar a saída estruturada da impressora de linha **IBM 1403** (`prt00e.txt`).

## Interface

- [`cobol/LOANCALC.cbl`](./cobol/LOANCALC.cbl): Programa COBOL-74 (`PROGRAM-ID. LOANCALC`) com entrada posicional fixa de 80 bytes em `SYSIN` (`WS-IN-RECORD`) e saída delimitada por `|` em `SYSOUT` (`WS-OUT-LINE`, prefixo `LOANRES|`).
  - Parágrafos principais: `0000-MAIN`, `1000-READ-INPUT`, `2000-PROCESS-RECORD`, `2100-RESET-WORK-FIELDS`, `2200-VALIDATE-AND-CALCULATE` / `2200-EXIT`, `2300-ASSIGN-RISK-TIER`, `2400-COMPUTE-LOAN`, `2500-EVALUATE-DTI`, `2900-WRITE-OUTPUT`.
- [`jcl/LOANCALC.jcl`](./jcl/LOANCALC.jcl): Job MVS 3.8j (`//LOANCALC JOB`) que invoca a procedure catalogada `COBUCLG` (compilador `IKFCBL00`, linkage editor e execução `GO`) com 7 cartões de teste em `GO.SYSIN` encerrados por `EOF`.
- [`cobol/LOANBAT.cbl`](./cobol/LOANBAT.cbl): Programa batch noturno (EOD) em COBOL-74 (`PROGRAM-ID. LOANBAT`) que estende `LOANCALC` com acumuladores de fechamento (`2800-ACCUMULATE-TOTALS` e `3000-WRITE-SUMMARY`), emitindo `LOANRES|` por registro e trailer consolidado `BATCHSUM|`.
- [`jcl/LOANBAT.jcl`](./jcl/LOANBAT.jcl): Job MVS 3.8j (`//LOANBAT JOB`) que compila e executa `LOANBAT.cbl` via `COBUCLG` para validação de paridade com o Java Cloud Run Job (`java-batch-job`).
- [`scripts/submit_jcl.py`](./scripts/submit_jcl.py):
  - `wait_for_port(host: str, port: int, timeout: float) -> None`
  - `submit_jcl_text(host: str, port: int, jcl_content: str) -> None`
  - `parse_loanres_lines(printer_chunk: str) -> List[Dict[str, str]]`
  - `submit_and_collect(host, port, jcl_path, printer_file, timeout, start_marker, end_marker) -> tuple[List[Dict[str, str]], str]`
  - CLI entrypoint `main()` com argumentos `--host`, `--port`, `--jcl`, `--printer-file`, `--timeout`.

## Invariants

- [`cobol/LOANCALC.cbl:1-182`]: Código estritamente compatível com **IBM OS/VS COBOL (ANSI-74)** — linhas com no máximo 72 colunas, Área A (cols 8–11), Área B (cols 12–72), sem extensões COBOL-85 (`END-IF`, `EVALUATE`, `INITIALIZE`).
- [`cobol/LOANCALC.cbl:29-30`]: Literais `VALUE` decimais (`C-MIN-PRINCIPAL VALUE 1000.00.`, `C-MAX-PRINCIPAL VALUE 500000.00.`) devem conter ponto decimal explícito para alinhamento correto ao `V` no compilador `IKFCBL00`.
- [`cobol/LOANCALC.cbl:91`]: O parágrafo `2200-VALIDATE-AND-CALCULATE` usa `GO TO 2200-EXIT` para saída antecipada em rejeições e **deve** ser invocado via `PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.`.
- [`cobol/LOANCALC.cbl:149-158`]: A taxa mensal (`WS-MONTHLY-RATE PIC 9V9(06)`) é arredondada para 6 casas decimais (`ROUNDED`) antes do cálculo de `WS-TOTAL-INTEREST`.
- [`jcl/LOANCALC.jcl:1-215`]: O fonte COBOL embutido em `//COB.SYSIN DD *` deve permanecer sincronizado com `cobol/LOANCALC.cbl`.

## Side Effects

- [`scripts/submit_jcl.py:submit_jcl_text`]: Abre conexão TCP na porta `3505` do container `mainframe-tk5` e envia stream ASCII encerrado com `SHUT_WR` (EOF para o dispositivo `000C 3505 sockdev`).
- [`scripts/submit_jcl.py:submit_and_collect`]: Faz leitura incremental (polling) do arquivo de impressora compartilhado `/opt/tk5/prt/prt00e.txt` até encontrar os marcadores `LOANCALC-START` e `LOANCALC-END`.
- A execução do job no MVS 3.8j gera spool JES2 na impressora `PRINTER1` (`SYSOUT=A`), gravando em `/opt/tk5/prt/prt00e.txt`.

## Verification

- Run: `docker compose up --abort-on-container-exit --exit-code-from parity-tests`
