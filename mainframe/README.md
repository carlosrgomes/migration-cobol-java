# mainframe

## Overview

Legacy mainframe package containing the **COBOL-74** banking programs (`LOANCALC.cbl` and `LOANBAT.cbl`), the **MVS 3.8j (Hercules TK5)** JCL compile/link/execute jobs (`LOANCALC.jcl` and `LOANBAT.jcl`), and the Python submission utility (`submit_jcl.py`) that submits JCL streams over the **IBM 3505** TCP card reader (port `3505`) and parses structured output from the **IBM 1403** line printer (`prt00e.txt`).

## Interface

- [`cobol/LOANCALC.cbl`](./cobol/LOANCALC.cbl): ANSI-74 COBOL program (`PROGRAM-ID. LOANCALC`) reading 80-byte fixed-width records from `SYSIN` (`WS-IN-RECORD`) and writing pipe-delimited results (`WS-OUT-LINE`, prefix `LOANRES|`) to `SYSOUT`.
  - Core paragraphs: `0000-MAIN`, `1000-READ-INPUT`, `2000-PROCESS-RECORD`, `2100-RESET-WORK-FIELDS`, `2200-VALIDATE-AND-CALCULATE` / `2200-EXIT`, `2300-ASSIGN-RISK-TIER`, `2400-COMPUTE-LOAN`, `2500-EVALUATE-DTI`, `2900-WRITE-OUTPUT`.
- [`jcl/LOANCALC.jcl`](./jcl/LOANCALC.jcl): MVS 3.8j job (`//LOANCALC JOB`) invoking cataloged procedure `COBUCLG` (`IKFCBL00` compiler, linkage editor, and `GO` step) with 7 test cards in `GO.SYSIN` terminated by `EOF`.
- [`cobol/LOANBAT.cbl`](./cobol/LOANBAT.cbl): Nightly End-of-Day (EOD) COBOL-74 batch program (`PROGRAM-ID. LOANBAT`) extending `LOANCALC` with closing accumulators (`2800-ACCUMULATE-TOTALS` and `3000-WRITE-SUMMARY`), emitting `LOANRES|` per record plus the summary trailer `BATCHSUM|`.
- [`jcl/LOANBAT.jcl`](./jcl/LOANBAT.jcl): MVS 3.8j job (`//LOANBAT JOB`) compiling and running `LOANBAT.cbl` via `COBUCLG` for parity validation against `java-batch-job`.
- [`scripts/submit_jcl.py`](./scripts/submit_jcl.py):
  - `wait_for_port(host: str, port: int, timeout: float) -> None`
  - `submit_jcl_text(host: str, port: int, jcl_content: str) -> None`
  - `parse_loanres_lines(printer_chunk: str) -> List[Dict[str, str]]`
  - `submit_and_collect(host, port, jcl_path, printer_file, timeout, start_marker, end_marker) -> tuple[List[Dict[str, str]], str]`
  - CLI entrypoint `main()` accepting `--host`, `--port`, `--jcl`, `--printer-file`, `--timeout`.

## Invariants

- [`cobol/LOANCALC.cbl:1-182`]: Strictly compliant with **IBM OS/VS COBOL (ANSI-74)** — max 72 columns per line, Area A (cols 8–11), Area B (cols 12–72), with no COBOL-85 extensions (`END-IF`, `EVALUATE`, `INITIALIZE`).
- [`cobol/LOANCALC.cbl:29-30`]: Decimal `VALUE` literals (`C-MIN-PRINCIPAL VALUE 1000.00.`, `C-MAX-PRINCIPAL VALUE 500000.00.`) must include an explicit decimal point for proper `V` alignment under `IKFCBL00`.
- [`cobol/LOANCALC.cbl:91`]: `2200-VALIDATE-AND-CALCULATE` uses `GO TO 2200-EXIT` for early rejection exits and **must** be invoked with `PERFORM 2200-VALIDATE-AND-CALCULATE THRU 2200-EXIT.`.
- [`cobol/LOANCALC.cbl:149-158`]: Monthly interest rate (`WS-MONTHLY-RATE PIC 9V9(06)`) is rounded to 6 decimal places (`ROUNDED`) before computing `WS-TOTAL-INTEREST`.
- [`jcl/LOANCALC.jcl`], [`jcl/LOANBAT.jcl`]: Embedded COBOL sources in `//COB.SYSIN DD *` must stay synchronized with `cobol/LOANCALC.cbl` and `cobol/LOANBAT.cbl`.

## Side Effects

- [`scripts/submit_jcl.py:submit_jcl_text`]: Opens a TCP socket to port `3505` on `mainframe-tk5` and sends ASCII JCL followed by `SHUT_WR` (EOF signal for device `000C 3505 sockdev`).
- [`scripts/submit_jcl.py:submit_and_collect`]: Polls the shared printer file `/opt/tk5/prt/prt00e.txt` until both start and end markers appear.
- Running jobs on MVS 3.8j produces JES2 spool output on `PRINTER1` (`SYSOUT=A`), appending to `/opt/tk5/prt/prt00e.txt`.

## Verification

- Run: `docker compose build && docker compose run --rm parity-tests && docker compose down`
