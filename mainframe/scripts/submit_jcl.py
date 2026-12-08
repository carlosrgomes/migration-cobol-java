#!/usr/bin/env python3
"""
Submits a JCL job to Hercules MVS 3.8j (TK5) via the 3505 TCP Card Reader
and parses structured LOANRES| output from the 1403 line printer (prt00e.txt).
"""

from __future__ import annotations

import argparse
import os
import socket
import sys
import time
from decimal import Decimal
from pathlib import Path
from typing import Dict, List


def wait_for_port(host: str, port: int, timeout: float = 120.0) -> None:
    """Wait until a TCP port is accepting connections."""
    deadline = time.time() + timeout
    last_err: Exception | None = None
    while time.time() < deadline:
        try:
            with socket.create_connection((host, port), timeout=3.0):
                return
        except OSError as exc:
            last_err = exc
            time.sleep(2.0)
    raise TimeoutError(f"Timed out waiting for {host}:{port} ({last_err})")


def submit_jcl_text(host: str, port: int, jcl_content: str) -> None:
    """Send JCL lines to Hercules 3505 socket card reader."""
    normalized = jcl_content.replace("\r\n", "\n").encode("ascii")
    with socket.create_connection((host, port), timeout=15.0) as sock:
        sock.sendall(normalized)
        sock.shutdown(socket.SHUT_WR)


def parse_loanres_lines(printer_chunk: str) -> List[Dict[str, str]]:
    """Extract structured LOANRES| records from MVS SYSOUT printer text."""
    results: List[Dict[str, str]] = []
    for raw_line in printer_chunk.splitlines():
        line = raw_line.strip()
        if "LOANRES|" not in line:
            continue
        payload = line[line.index("LOANRES|") :]
        parts = payload.split("|")
        if len(parts) != 10:
            continue
        results.append(
            {
                "customerId": parts[1].strip(),
                "status": parts[2].strip(),
                "reason": parts[3].strip(),
                "riskTier": parts[4].strip(),
                "annualInterestRate": str(Decimal(parts[5].strip()).quantize(Decimal("0.0001"))),
                "originationFee": str(Decimal(parts[6].strip()).quantize(Decimal("0.01"))),
                "totalInterest": str(Decimal(parts[7].strip()).quantize(Decimal("0.01"))),
                "totalPayable": str(Decimal(parts[8].strip()).quantize(Decimal("0.01"))),
                "monthlyPayment": str(Decimal(parts[9].strip()).quantize(Decimal("0.01"))),
            }
        )
    return results


def submit_and_collect(
    host: str,
    port: int,
    jcl_path: Path,
    printer_file: Path,
    timeout: float = 90.0,
    start_marker: str = "LOANCALC-START",
    end_marker: str = "LOANCALC-END",
) -> tuple[List[Dict[str, str]], str]:
    """
    Submit JCL to Hercules and wait for the job output in prt00e.txt.
    Returns (parsed_records, raw_printer_chunk).
    """
    wait_for_port(host, port, timeout=timeout)
    # Give Hercules 000C sockdev time to finish closing the probe socket
    time.sleep(1.5)

    offset = printer_file.stat().st_size if printer_file.exists() else 0
    jcl_content = jcl_path.read_text(encoding="ascii")
    submit_jcl_text(host, port, jcl_content)

    deadline = time.time() + timeout
    while time.time() < deadline:
        if printer_file.exists():
            with printer_file.open("r", encoding="latin-1", errors="replace") as fh:
                fh.seek(offset)
                chunk = fh.read()
            if start_marker in chunk and end_marker in chunk:
                # Isolate the block between start_marker and end_marker
                start_idx = chunk.rfind(start_marker)
                end_idx = chunk.find(end_marker, start_idx)
                if end_idx != -1:
                    block = chunk[start_idx : end_idx + len(end_marker)]
                    return parse_loanres_lines(block), chunk
        time.sleep(1.5)

    raise TimeoutError(
        f"Timed out after {timeout}s waiting for '{end_marker}' in {printer_file}"
    )


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Submit JCL to Hercules MVS 3.8j (TK5) and parse LOANCALC results."
    )
    parser.add_argument("--host", default=os.getenv("MAINFRAME_HOST", "localhost"))
    parser.add_argument("--port", type=int, default=int(os.getenv("MAINFRAME_RDR_PORT", "3505")))
    parser.add_argument(
        "--jcl",
        type=Path,
        default=Path(__file__).resolve().parent.parent / "jcl" / "LOANCALC.jcl",
    )
    parser.add_argument(
        "--printer-file",
        type=Path,
        default=Path(os.getenv("MAINFRAME_PRINTER_FILE", "/opt/tk5/prt/prt00e.txt")),
    )
    parser.add_argument("--timeout", type=float, default=90.0)
    args = parser.parse_args()

    records, _ = submit_and_collect(
        host=args.host,
        port=args.port,
        jcl_path=args.jcl,
        printer_file=args.printer_file,
        timeout=args.timeout,
    )
    print(f"Mainframe MVS 3.8j retornou {len(records)} registros:")
    for rec in records:
        print(rec)
    return 0


if __name__ == "__main__":
    sys.exit(main())
