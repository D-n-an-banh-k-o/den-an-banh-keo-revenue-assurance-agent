"""Gemini API client (FAST / PRO) with fail-closed Zero-PII guard and Structured JSON."""

from __future__ import annotations

import argparse
import json
import os
import sqlite3
import sys
import time
from pathlib import Path
from typing import Literal

from dotenv import load_dotenv
from google import genai
from pydantic import BaseModel, Field

AI_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = AI_DIR.parent
if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from app.pii_guard import assert_zero_pii, mask_pii  # noqa: E402
from app.prompts import (  # noqa: E402
    DEFAULT_TIMEOUT_MS,
    MODEL_TIERS,
    REMEDIATION_SYSTEM_INSTRUCTION,
    build_diagnosis_prompt,
)

DEFAULT_SQLITE_PATH = (
    REPO_ROOT.parent
    / "data"
    / "H4B S1_Round 2_Topic 2_dataset"
    / "ai-merchant-revenue-assurance"
    / "data"
    / "revenue_assurance.sqlite"
)


def _resolve_sqlite_path() -> Path:
    env_path = os.getenv("SQLITE_DB_PATH") or os.getenv("SOURCE_DB_PATH")
    return Path(env_path).expanduser() if env_path else DEFAULT_SQLITE_PATH


class RemediationDiagnosis(BaseModel):
    """Structured JSON output schema for revenue assurance diagnosis."""

    order_id: str = Field(description="Mã đơn hàng được phân tích.")
    root_cause_code: str = Field(description="Mã nguyên nhân gốc từ Engine.")
    priority_tier: Literal["P1_CUSTOMER_MONEY", "P2_MERCHANT_RISK", "P3_ACCOUNTING", "P4_NO_ACTION"] = Field(
        description="Mức ưu tiên theo quy tắc Customer-Money-First."
    )
    summary_vi: str = Field(description="Tóm tắt ngắn gọn 1–2 câu bằng tiếng Việt có dấu, dễ hiểu.")
    evidence_refs: list[str] = Field(description="Danh sách mã chứng từ liên quan (không chứa PII).")
    recommended_action: str = Field(description="Hành động đề xuất ở trạng thái chờ duyệt, viết bằng tiếng Việt có dấu.")
    approval_level: Literal["NONE", "1_LEVEL", "2_LEVEL_MAKER_CHECKER"] = Field(
        description="Cấp phê duyệt bắt buộc (> 1.000.000 VND hoặc sửa sổ -> 2_LEVEL_MAKER_CHECKER)."
    )
    requires_maker_checker: bool = Field(description="True nếu cần 2 người duyệt khác nhau.")


def load_sample_case(order_id: str = "ORD-00373") -> dict:
    """Load a real order + payment + merchant snippet from SQLite (raw PII before masking)."""
    sqlite_path = _resolve_sqlite_path()
    if not sqlite_path.exists():
        return {
            "order_id": order_id,
            "merchant_id": "MCH-011",
            "customer_name": "Khách Hàng Mẫu",
            "customer_phone_masked": "090***000",
            "gmv_vnd": 999000,
            "root_cause_code": "DUPLICATE_CAPTURE",
            "open_exposure_vnd": -922807,
            "is_exception": 1,
            "evidence": {"payment_ids": ["PAY-000368", "PAY-000369"], "payer_name": "KHACH HANG MAU"},
        }

    conn = sqlite3.connect(f"file:{sqlite_path}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    try:
        order = dict(
            conn.execute(
                "SELECT order_id, merchant_id, channel_code, fulfillment_status, gmv_vnd, "
                "customer_payable_vnd, customer_name, customer_phone_masked, ship_city, note "
                "FROM sales_orders WHERE order_id = ?",
                (order_id,),
            ).fetchone()
        )
        payments = [
            dict(r)
            for r in conn.execute(
                "SELECT payment_id, provider_code, status, amount_vnd, fee_vnd, net_vnd, payer_name, description "
                "FROM payments WHERE order_id = ?",
                (order_id,),
            )
        ]
        merchant = dict(
            conn.execute(
                "SELECT merchant_id, legal_name, trade_name, mst, address, bank_account_no, contact_email, size_band "
                "FROM merchants WHERE merchant_id = ?",
                (order["merchant_id"],),
            ).fetchone()
        )
        rc = conn.execute(
            "SELECT root_cause_code, is_exception, loss_stage, default_owner, name_vi, default_action_vi "
            "FROM root_causes WHERE root_cause_code = ?",
            ("DUPLICATE_CAPTURE",),
        ).fetchone()
        engine_facts = dict(rc) if rc else {}
        engine_facts.setdefault("root_cause_code", "DUPLICATE_CAPTURE")
        engine_facts.setdefault("is_exception", 1)
        engine_facts["open_exposure_vnd"] = (
            -sum(int(p["net_vnd"]) for p in payments[1:]) if len(payments) > 1 else -922807
        )
    finally:
        conn.close()

    return {
        "order": order,
        "payments": payments,
        "merchant": merchant,
        "engine_facts": engine_facts,
    }


def diagnose_case(raw_payload: dict, tier: str = "FAST") -> tuple[RemediationDiagnosis, float]:
    """Mask PII, enforce fail-closed guard, call Gemini with Structured JSON, and verify output."""
    load_dotenv(REPO_ROOT / ".env")
    load_dotenv(AI_DIR / ".env")
    api_key = os.getenv("GEMINI_API_KEY")
    if not api_key or api_key == "your_gemini_api_key_here":
        raise RuntimeError("Thiếu GEMINI_API_KEY trong biến môi trường hoặc file .env.")

    model_name = MODEL_TIERS[tier.upper()]
    safe_payload = mask_pii(raw_payload)
    assert_zero_pii(safe_payload)

    client = genai.Client(api_key=api_key, http_options={"timeout": DEFAULT_TIMEOUT_MS})
    prompt = build_diagnosis_prompt(json.dumps(safe_payload, ensure_ascii=False))

    t0 = time.perf_counter()
    interaction = client.interactions.create(
        model=model_name,
        system_instruction=REMEDIATION_SYSTEM_INSTRUCTION,
        input=prompt,
        response_format={
            "type": "text",
            "mime_type": "application/json",
            "schema": RemediationDiagnosis.model_json_schema(),
        },
        store=False,
    )
    elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)

    parsed = RemediationDiagnosis.model_validate_json(interaction.output_text)
    assert_zero_pii(parsed.model_dump())
    return parsed, elapsed_ms


def run_spike(tier: str = "FAST", runs: int = 5, order_id: str = "ORD-00373") -> list[dict]:
    """Run consecutive structured-JSON spike calls for a given model tier."""
    raw_payload = load_sample_case(order_id=order_id)
    model_name = MODEL_TIERS[tier.upper()]
    results: list[dict] = []

    for idx in range(1, runs + 1):
        parsed, elapsed_ms = diagnose_case(raw_payload, tier=tier)
        results.append(
            {
                "run": idx,
                "tier": tier.upper(),
                "model": model_name,
                "latency_ms": elapsed_ms,
                "output": parsed.model_dump(),
            }
        )
        print(
            f"[{idx}/{runs}] {tier.upper()} ({model_name}) OK in {elapsed_ms} ms "
            f"-> {parsed.root_cause_code} / {parsed.approval_level}"
        )
    return results


def main() -> None:
    parser = argparse.ArgumentParser(description="Run Gemini FAST/PRO structured JSON spike.")
    parser.add_argument("--tier", choices=["FAST", "PRO"], default="FAST")
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--order-id", default="ORD-00373")
    args = parser.parse_args()

    results = run_spike(tier=args.tier, runs=args.runs, order_id=args.order_id)
    print(json.dumps({"passed": len(results), "total": args.runs, "sample": results[0]}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()

