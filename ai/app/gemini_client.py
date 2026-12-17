"""Gemini API client (FAST / PRO) with fail-closed Zero-PII guard, caching & deterministic fallback."""

from __future__ import annotations

import argparse
import json
import os
import re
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
    BRANCH1_ACCOUNTANT_INSTRUCTION,
    BRANCH1_OWNER_INSTRUCTION,
    DEFAULT_TIMEOUT_MS,
    FAST_TIMEOUT_MS,
    MODEL_TIERS,
    REMEDIATION_SYSTEM_INSTRUCTION,
    build_branch1_explain_prompt,
    build_diagnosis_prompt,
)
from app.schemas import ExplainRequest, ExplainResponse, LlmExplainOutput  # noqa: E402

DEFAULT_SQLITE_PATH = (
    REPO_ROOT.parent
    / "data"
    / "H4B S1_Round 2_Topic 2_dataset"
    / "ai-merchant-revenue-assurance"
    / "data"
    / "revenue_assurance.sqlite"
)

# In-memory cache keyed by (orderId, viewMode, rootCauseCode, openExposureVnd)
_EXPLAIN_CACHE: dict[tuple[str, str, str, int], ExplainResponse] = {}

# Accounting code pattern forbidden in owner mode
_RE_OWNER_FORBIDDEN_ACCOUNTS = re.compile(
    r"\b(?:TK\s*(?:112|131|138|511|642|3387)|Nợ\s*(?:112|131|138|642)|Có\s*(?:131|138|511|3387))\b",
    re.IGNORECASE,
)


def clear_explain_cache() -> None:
    """Clear in-memory Branch 1 cache (useful for testing)."""
    _EXPLAIN_CACHE.clear()


def _resolve_sqlite_path() -> Path:
    env_path = os.getenv("SQLITE_DB_PATH") or os.getenv("SOURCE_DB_PATH")
    return Path(env_path).expanduser() if env_path else DEFAULT_SQLITE_PATH


def _format_vnd(amount: int) -> str:
    sign = "-" if amount < 0 else ""
    return f"{sign}{abs(amount):,}".replace(",", ".") + "đ"


def _extract_canonical_evidence_refs(req: ExplainRequest) -> list[str]:
    ev = req.evidenceRecords
    refs: list[str] = [ev.orderId]
    if ev.contractId:
        refs.append(ev.contractId)
    refs.extend(ev.paymentIds)
    refs.extend(ev.settlementIds)
    refs.extend(ev.bankStatementIds)
    refs.extend(ev.shipmentIds)
    refs.extend(ev.refundIds)
    refs.extend(ev.glJournalIds)
    refs.extend(ev.ticketIds)
    # Deduplicate preserving order
    seen: set[str] = set()
    ordered: list[str] = []
    for item in refs:
        if item and item not in seen:
            seen.add(item)
            ordered.append(item)
    return ordered


def build_deterministic_explain_fallback(req: ExplainRequest, latency_ms: float = 0.0) -> ExplainResponse:
    """Deterministic Zero-Arithmetic fallback when Gemini times out, errors, or violates guardrails."""
    refs = _extract_canonical_evidence_refs(req)
    refs_str = ", ".join(refs)
    exposure_str = _format_vnd(req.openExposureVnd)
    is_owner = req.viewMode == "owner"

    if req.isInTransit or req.rootCauseCode == "IN_TRANSIT":
        deadline = req.graceDeadline or req.expectedPayoutDate or "hạn quyết toán"
        cause_vi = (
            f"Đơn {req.orderId} ({refs_str}) đang trên đường quyết toán đúng lịch, chưa phát sinh thất thoát (0đ)."
            if is_owner
            else f"Đơn {req.orderId} thuộc nhóm IN_TRANSIT (chứng từ {refs_str}); tại mốc đối soát còn trong hạn đến hết {deadline} (+1 ngày làm việc ân hạn), openExposureVnd = 0đ."
        )
        proposal_vi = (
            f"Không hành động / Chưa cần khiếu nại — chờ đến hết ngày {deadline} (+1 ngày ân hạn)."
        )
        draft_text = (
            f"[KHÓA — IN_TRANSIT] Chưa đến hạn khiếu nại cho đơn {req.orderId}. "
            f"Chỉ theo dõi đến hết ngày {deadline} (+1 ngày ân hạn)."
        )
        proposal_status: Literal["PROPOSED", "NO_ACTION"] = "NO_ACTION"
    elif req.openExposureVnd < 0:
        cause_vi = (
            f"Ưu tiên số 1 (Tiền khách hàng): Đơn {req.orderId} ({refs_str}) đang giữ thừa {exposure_str} của khách [BUYER_NAME_MASKED]."
            if is_owner
            else f"Ưu tiên số 1 (P1 Customer-Money-First): Đơn {req.orderId} phát sinh {req.rootCauseCode} với openExposureVnd = {exposure_str} qua chứng từ {refs_str}."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({req.approvalRequiredLevels} cấp): Xác nhận hồ sơ hoàn trả {_format_vnd(abs(req.openExposureVnd))} cho khách trong 24 giờ (Propose-Only)."
            if is_owner
            else f"Đề xuất chờ duyệt ({req.approvalRequiredLevels} cấp Maker-Checker): Ghi nhận tạm giữ TK 3387 số tiền {_format_vnd(abs(req.openExposureVnd))} và trình duyệt hoàn/void giao dịch trùng trong 24h (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề nghị hoàn/void giao dịch trùng cho đơn {req.orderId} "
            f"(Chứng từ: {refs_str}). Khách: [BUYER_NAME_MASKED] • Số tiền net: {_format_vnd(abs(req.openExposureVnd))} • STK: [ACCOUNT_MASKED]."
        )
        proposal_status = "PROPOSED"
    elif req.openExposureVnd == 0 and req.isException:
        cause_vi = (
            f"Đơn {req.orderId} ({refs_str}) không bị mất tiền (0đ), tiền thực nhận đã đủ theo biểu phí mới — chỉ lệch ghi nhận sổ nội bộ."
            if is_owner
            else f"Đơn {req.orderId} phát sinh {req.rootCauseCode} (openExposureVnd = 0đ, isException = true, chứng từ {refs_str}): cổng thanh toán đã trả đủ, chỉ lệch hạch toán trên sổ."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({req.approvalRequiredLevels} cấp): Không khiếu nại cổng thanh toán, chỉ xác nhận cập nhật lại sổ theo dõi (Propose-Only)."
            if is_owner
            else f"Đề xuất chờ duyệt ({req.approvalRequiredLevels} cấp Maker-Checker): Không khiếu nại cổng; lập bút toán điều chỉnh sổ (Nợ 642 / Có 131) theo chứng từ {refs_str} (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề xuất điều chỉnh sổ nội bộ cho đơn {req.orderId} "
            f"(Chứng từ: {refs_str}, không khiếu nại cổng). Khách: [BUYER_NAME_MASKED]."
        )
        proposal_status = "PROPOSED"
    else:
        cause_vi = (
            f"Đơn {req.orderId} ({refs_str}) đã quá hạn nhận tiền với số tiền còn thiếu {exposure_str}."
            if is_owner
            else f"Đơn {req.orderId} phát sinh {req.rootCauseCode} (chứng từ {refs_str}), openExposureVnd = {exposure_str}."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({req.approvalRequiredLevels} cấp): Gửi hồ sơ nhắc đối tác đối soát và thanh toán {exposure_str} (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề nghị đối soát và thanh toán khoản quá hạn {exposure_str} cho đơn {req.orderId} "
            f"(Chứng từ: {refs_str}). Khách: [BUYER_NAME_MASKED] • STK nhận: [ACCOUNT_MASKED]."
        )
        proposal_status = "PROPOSED"

    return ExplainResponse(
        orderId=req.orderId,
        merchantId=req.merchantId,
        viewMode=req.viewMode,
        rootCauseCode=req.rootCauseCode,
        priorityTier=req.priorityTier,
        openExposureVnd=req.openExposureVnd,
        expectedPayoutDate=req.expectedPayoutDate,
        graceDeadline=req.graceDeadline,
        isInTransit=req.isInTransit,
        approvalRequiredLevels=req.approvalRequiredLevels,
        changesBooks=req.changesBooks,
        proposalStatus=proposal_status,
        causeVi=cause_vi,
        proposalVi=proposal_vi,
        draftText=draft_text,
        evidenceRefs=refs,
        modelUsed="deterministic-fallback",
        cached=False,
        fallbackUsed=True,
        latencyMs=latency_ms,
    )


def explain_order(req: ExplainRequest, use_cache: bool = True) -> ExplainResponse:
    """Branch 1 (FAST): Zero-PII, Zero-Arithmetic explanation + 1-click Propose-Only draft."""
    cache_key = (req.orderId, req.viewMode, req.rootCauseCode, req.openExposureVnd)
    if use_cache and cache_key in _EXPLAIN_CACHE:
        hit = _EXPLAIN_CACHE[cache_key]
        return hit.model_copy(update={"cached": True, "latencyMs": 0.1})

    # Fail-closed Zero-PII check before leaving process
    raw_dict = req.model_dump()
    safe_dict = mask_pii(raw_dict)
    assert_zero_pii(safe_dict)

    load_dotenv(REPO_ROOT / ".env")
    load_dotenv(AI_DIR / ".env")
    api_key = os.getenv("GEMINI_API_KEY")

    canonical_refs = _extract_canonical_evidence_refs(req)
    is_in_transit = req.isInTransit or req.rootCauseCode == "IN_TRANSIT"
    proposal_status: Literal["PROPOSED", "NO_ACTION"] = "NO_ACTION" if is_in_transit else "PROPOSED"

    if not api_key or api_key == "your_gemini_api_key_here":
        fallback = build_deterministic_explain_fallback(req, latency_ms=0.5)
        if use_cache:
            _EXPLAIN_CACHE[cache_key] = fallback
        return fallback

    model_name = MODEL_TIERS["FAST"]
    system_instruction = (
        BRANCH1_OWNER_INSTRUCTION if req.viewMode == "owner" else BRANCH1_ACCOUNTANT_INSTRUCTION
    )
    prompt = build_branch1_explain_prompt(
        json.dumps(safe_dict, ensure_ascii=False),
        view_mode=req.viewMode,
    )

    t0 = time.perf_counter()
    try:
        client = genai.Client(api_key=api_key, http_options={"timeout": FAST_TIMEOUT_MS})
        interaction = client.interactions.create(
            model=model_name,
            system_instruction=system_instruction,
            input=prompt,
            response_format={
                "type": "text",
                "mime_type": "application/json",
                "schema": LlmExplainOutput.model_json_schema(),
            },
            store=False,
        )
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        parsed = LlmExplainOutput.model_validate_json(interaction.output_text)

        # Post-validation 1: Zero-PII on LLM output
        assert_zero_pii(parsed.model_dump())

        # Post-validation 2: Owner mode must not leak accounting codes
        if req.viewMode == "owner":
            combined = f"{parsed.cause_vi} {parsed.proposal_vi} {parsed.draft_text}"
            if _RE_OWNER_FORBIDDEN_ACCOUNTS.search(combined):
                raise ValueError("Owner mode output leaked accounting account code")

        # Post-validation 3: Lock IN_TRANSIT draft strictly to non-action
        draft_text = parsed.draft_text
        if is_in_transit:
            deadline = req.graceDeadline or req.expectedPayoutDate or "hạn quyết toán"
            draft_text = (
                f"[KHÓA — IN_TRANSIT] Chưa đến hạn khiếu nại cho đơn {req.orderId}. "
                f"Chỉ theo dõi đến hết ngày {deadline} (+1 ngày ân hạn)."
            )

        # Ground evidence_refs strictly to canonical Engine evidenceRecords
        grounded_refs = [r for r in parsed.evidence_refs if r in canonical_refs] or canonical_refs

        response = ExplainResponse(
            orderId=req.orderId,
            merchantId=req.merchantId,
            viewMode=req.viewMode,
            rootCauseCode=req.rootCauseCode,
            priorityTier=req.priorityTier,
            openExposureVnd=req.openExposureVnd,
            expectedPayoutDate=req.expectedPayoutDate,
            graceDeadline=req.graceDeadline,
            isInTransit=is_in_transit,
            approvalRequiredLevels=req.approvalRequiredLevels,
            changesBooks=req.changesBooks,
            proposalStatus=proposal_status,
            causeVi=parsed.cause_vi,
            proposalVi=parsed.proposal_vi,
            draftText=draft_text,
            evidenceRefs=grounded_refs,
            modelUsed=model_name,
            cached=False,
            fallbackUsed=False,
            latencyMs=elapsed_ms,
        )
    except Exception:
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        response = build_deterministic_explain_fallback(req, latency_ms=elapsed_ms)

    if use_cache:
        _EXPLAIN_CACHE[cache_key] = response
    return response


# --- MS1-02 Spike compatibility helpers ---


class RemediationDiagnosis(BaseModel):
    """Structured JSON output schema for MS1-02 spike compatibility."""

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
