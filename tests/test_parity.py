"""
Testes de paridade ponta a ponta (Mainframe COBOL MVS 3.8j vs API Java 21 Spring Boot).

Submete o job JCL LOANCALC.jcl no emulador Hercules MVS 3.8j (TK5) via leitor
de cartoes 3505, coleta os resultados impressos pelo JES2 em prt00e.txt,
envia exatamente os mesmos 7 cenarios para a API Java REST e valida paridade
absoluta de decisao, faixa de risco, taxa e valores monetarios (centavo a centavo).
"""

from __future__ import annotations

import os
import sys
import time
from decimal import Decimal
from pathlib import Path
from typing import Any, Dict, List

import pytest
import requests

ROOT_DIR = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT_DIR / "mainframe" / "scripts"))

from submit_jcl import submit_and_collect, wait_for_port  # noqa: E402

MAINFRAME_HOST = os.getenv("MAINFRAME_HOST", "mainframe-tk5")
MAINFRAME_RDR_PORT = int(os.getenv("MAINFRAME_RDR_PORT", "3505"))
MAINFRAME_PRINTER_FILE = Path(os.getenv("MAINFRAME_PRINTER_FILE", "/opt/tk5/prt/prt00e.txt"))
MAINFRAME_HARDCOPY_LOG = Path(os.getenv("MAINFRAME_HARDCOPY_LOG", "/opt/tk5/log/hardcopy.log"))
JAVA_API_URL = os.getenv("JAVA_API_URL", "http://loan-api:8080")
JAVA_BATCH_OUTPUT_FILE = Path(os.getenv("JAVA_BATCH_OUTPUT_FILE", "/data/output/loans_eod_out.txt"))
JCL_PATH = ROOT_DIR / "mainframe" / "jcl" / "LOANCALC.jcl"
BATCH_JCL_PATH = ROOT_DIR / "mainframe" / "jcl" / "LOANBAT.jcl"

TEST_SCENARIOS: List[Dict[str, Any]] = [
    {
        "customerId": "CUST000001",
        "principal": "10000.00",
        "termMonths": 24,
        "creditScore": 780,
        "annualIncome": "120000.00",
        "description": "Tier A aprovado",
    },
    {
        "customerId": "CUST000002",
        "principal": "50000.00",
        "termMonths": 36,
        "creditScore": 700,
        "annualIncome": "180000.00",
        "description": "Tier B aprovado",
    },
    {
        "customerId": "CUST000003",
        "principal": "25000.00",
        "termMonths": 48,
        "creditScore": 550,
        "annualIncome": "60000.00",
        "description": "Tier C aprovado",
    },
    {
        "customerId": "CUST000004",
        "principal": "80000.00",
        "termMonths": 12,
        "creditScore": 760,
        "annualIncome": "48000.00",
        "description": "DTI acima de 30% -> revisao manual",
    },
    {
        "customerId": "CUST000005",
        "principal": "500.00",
        "termMonths": 12,
        "creditScore": 800,
        "annualIncome": "100000.00",
        "description": "Valor abaixo do minimo -> rejeitado",
    },
    {
        "customerId": "CUST000006",
        "principal": "15000.00",
        "termMonths": 3,
        "creditScore": 750,
        "annualIncome": "120000.00",
        "description": "Prazo abaixo do minimo -> rejeitado",
    },
    {
        "customerId": "CUST000007",
        "principal": "15000.00",
        "termMonths": 24,
        "creditScore": 450,
        "annualIncome": "120000.00",
        "description": "Score abaixo de 500 -> rejeitado",
    },
]


def wait_for_mvs_jes2_ready(timeout: float = 180.0) -> None:
    """Wait for Hercules 3505 port AND MVS 3.8j JES2 IPL completion."""
    wait_for_port(MAINFRAME_HOST, MAINFRAME_RDR_PORT, timeout=timeout)

    deadline = time.time() + timeout
    while time.time() < deadline:
        if MAINFRAME_HARDCOPY_LOG.exists():
            content = MAINFRAME_HARDCOPY_LOG.read_text(encoding="latin-1", errors="replace")
            # TK5 IPL completion markers in hardcopy.log
            if any(
                marker in content
                for marker in (
                    "BSPSETPF ENDED",
                    "HASP099",
                    "ALL AVAILABLE FUNCTIONS COMPLETE",
                    "IST020I VTAM INITIALIZATION COMPLETE",
                )
            ):
                time.sleep(3.0)
                return
        time.sleep(2.0)

    # Fallback: if hardcopy log did not flush yet, wait a brief grace period
    print("Aviso: marcador HASP099 nao encontrado no hardcopy.log; prosseguindo com submissao JCL.")


def normalize_java_record(rec: Dict[str, Any]) -> Dict[str, str]:
    """Normalize Java API JSON response fields to exact decimal strings for comparison."""
    return {
        "customerId": str(rec["customerId"]).strip(),
        "status": str(rec["status"]).strip(),
        "reason": str(rec["reason"]).strip(),
        "riskTier": str(rec["riskTier"]).strip(),
        "annualInterestRate": str(Decimal(str(rec["annualInterestRate"])).quantize(Decimal("0.0001"))),
        "originationFee": str(Decimal(str(rec["originationFee"])).quantize(Decimal("0.01"))),
        "totalInterest": str(Decimal(str(rec["totalInterest"])).quantize(Decimal("0.01"))),
        "totalPayable": str(Decimal(str(rec["totalPayable"])).quantize(Decimal("0.01"))),
        "monthlyPayment": str(Decimal(str(rec["monthlyPayment"])).quantize(Decimal("0.01"))),
    }


@pytest.fixture(scope="module")
def cobol_results() -> Dict[str, Dict[str, str]]:
    """Compile and execute LOANCALC.cbl on real MVS 3.8j (Hercules TK5)."""
    print(f"\n[Mainframe] Aguardando IPL do MVS 3.8j em {MAINFRAME_HOST}:{MAINFRAME_RDR_PORT}...")
    wait_for_mvs_jes2_ready(timeout=180.0)

    print(f"[Mainframe] Submetendo {JCL_PATH.name} para o leitor de cartoes IBM 3505...")
    records, _ = submit_and_collect(
        host=MAINFRAME_HOST,
        port=MAINFRAME_RDR_PORT,
        jcl_path=JCL_PATH,
        printer_file=MAINFRAME_PRINTER_FILE,
        timeout=120.0,
    )
    assert len(records) == len(TEST_SCENARIOS), (
        f"Esperados {len(TEST_SCENARIOS)} registros do COBOL, recebidos {len(records)}: {records}"
    )
    return {r["customerId"]: r for r in records}


@pytest.fixture(scope="module")
def java_results() -> Dict[str, Dict[str, str]]:
    """Call modernized Java 21 Spring Boot REST API with the exact same scenarios."""
    payload = [
        {
            "customerId": s["customerId"],
            "principal": Decimal(s["principal"]),
            "termMonths": s["termMonths"],
            "creditScore": s["creditScore"],
            "annualIncome": Decimal(s["annualIncome"]),
        }
        for s in TEST_SCENARIOS
    ]
    json_payload = [
        {
            "customerId": p["customerId"],
            "principal": float(p["principal"]),
            "termMonths": p["termMonths"],
            "creditScore": p["creditScore"],
            "annualIncome": float(p["annualIncome"]),
        }
        for p in payload
    ]
    resp = requests.post(
        f"{JAVA_API_URL}/api/v1/loans/simulate/batch",
        json=json_payload,
        timeout=15.0,
    )
    assert resp.status_code == 200, f"Java API retornou HTTP {resp.status_code}: {resp.text}"
    data = resp.json()
    assert len(data) == len(TEST_SCENARIOS)
    return {r["customerId"]: normalize_java_record(r) for r in data}


def test_java_api_health() -> None:
    resp = requests.get(f"{JAVA_API_URL}/actuator/health", timeout=10.0)
    assert resp.status_code == 200
    assert resp.json()["status"] == "UP"


def test_single_endpoint_matches_batch(java_results: Dict[str, Dict[str, str]]) -> None:
    first = TEST_SCENARIOS[0]
    resp = requests.post(
        f"{JAVA_API_URL}/api/v1/loans/simulate",
        json={
            "customerId": first["customerId"],
            "principal": float(first["principal"]),
            "termMonths": first["termMonths"],
            "creditScore": first["creditScore"],
            "annualIncome": float(first["annualIncome"]),
        },
        timeout=10.0,
    )
    assert resp.status_code == 200
    assert normalize_java_record(resp.json()) == java_results[first["customerId"]]


@pytest.mark.parametrize("scenario", TEST_SCENARIOS, ids=lambda s: s["customerId"])
def test_cobol_java_exact_parity(
    scenario: Dict[str, Any],
    cobol_results: Dict[str, Dict[str, str]],
    java_results: Dict[str, Dict[str, str]],
) -> None:
    cid = scenario["customerId"]
    cobol_rec = cobol_results[cid]
    java_rec = java_results[cid]

    print(
        f"\n  [{cid}] ({scenario['description']})"
        f"\n    COBOL MVS 3.8j : {cobol_rec}"
        f"\n    Java 21 API    : {java_rec}"
    )

    assert java_rec == cobol_rec, (
        f"Divergencia de paridade para {cid}!\n"
        f"COBOL: {cobol_rec}\n"
        f"JAVA : {java_rec}"
    )


def _extract_batch_summary_line(text: str) -> str:
    block = text
    if "LOANBAT-START" in text and "LOANBAT-END" in text:
        start_idx = text.rfind("LOANBAT-START")
        end_idx = text.find("LOANBAT-END", start_idx)
        if end_idx != -1:
            block = text[start_idx:end_idx]
    for raw_line in block.splitlines():
        line = raw_line.strip()
        if line.startswith("BATCHSUM|"):
            return line
    raise AssertionError("Linha BATCHSUM| nao encontrada na saida do batch job.")


def test_cobol_loanbat_vs_java_cloud_run_job_parity() -> None:
    """Valida paridade 100% entre COBOL EOD batch LOANBAT.jcl e o Java 21 Cloud Run Job."""
    wait_for_mvs_jes2_ready(timeout=180.0)
    cobol_records, raw_chunk = submit_and_collect(
        host=MAINFRAME_HOST,
        port=MAINFRAME_RDR_PORT,
        jcl_path=BATCH_JCL_PATH,
        printer_file=MAINFRAME_PRINTER_FILE,
        timeout=120.0,
        start_marker="LOANBAT-START",
        end_marker="LOANBAT-END",
    )
    cobol_summary = _extract_batch_summary_line(raw_chunk)

    assert JAVA_BATCH_OUTPUT_FILE.exists(), f"Arquivo do Java Cloud Run Job nao encontrado: {JAVA_BATCH_OUTPUT_FILE}"
    java_output = JAVA_BATCH_OUTPUT_FILE.read_text(encoding="utf-8")
    java_summary = _extract_batch_summary_line(java_output)

    print(
        f"\n  [EOD BATCH JOB PARITY]"
        f"\n    COBOL MVS 3.8j LOANBAT : {cobol_summary}"
        f"\n    Java 21 Cloud Run Job  : {java_summary}"
    )
    assert len(cobol_records) == len(TEST_SCENARIOS)
    assert java_summary == cobol_summary, (
        f"Divergencia no totalizador EOD!\nCOBOL: {cobol_summary}\nJAVA : {java_summary}"
    )
