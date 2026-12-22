"""Gemini API client (FAST / PRO) with fail-closed Zero-PII guard, bounded cache & deterministic fallback."""

from __future__ import annotations

import argparse
import json
import os
import re
import sqlite3
import sys
import time
from collections import OrderedDict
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
    BRANCH1_TEMPERATURE,
    DEFAULT_TIMEOUT_MS,
    FAST_TIMEOUT_MS,
    FAST_TIMEOUT_SECONDS,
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

# Bounded LRU cache keyed by (merchantId, orderId, viewMode, rootCauseCode, openExposureVnd)
MAX_EXPLAIN_CACHE_SIZE: int = 256
_EXPLAIN_CACHE: OrderedDict[tuple[str, str, str, str, int], ExplainResponse] = OrderedDict()

# Accounting code pattern forbidden in owner mode (includes 641, 6422, 811)
_RE_OWNER_FORBIDDEN_ACCOUNTS = re.compile(
    r"(?:\b(?:TK|tài\s*khoản)\s*(?:111|112|131|138|511|521|641|642|6422|811|3331|3387|3388)\b"
    r"|\bNợ\s*/\s*Có\b"
    r"|\b(?:Nợ|Có)\s*(?:TK\s*)?(?:111|112|131|138|511|521|641|642|6422|811|3331|3387|3388)\b)",
    re.IGNORECASE,
)

# Extract VND amounts written in Vietnamese format (e.g. 922.807đ, 552đ, 1.000.000 VND / VNĐ / đồng)
_RE_VND_AMOUNT = re.compile(r"(?<![A-Za-z0-9_])(\d{1,3}(?:\.\d{3})+|\d+)\s*(?:đồng|đ|VNĐ|VND)\b", re.IGNORECASE)
_RE_PLAIN_INT = re.compile(r"(?<![A-Za-z0-9_])(\d{1,3}(?:\.\d{3})+|\d+)(?![A-Za-z0-9_])")

# Forbidden dispute/ticket phrasing for IN_TRANSIT proposals
_RE_IN_TRANSIT_FORBIDDEN_ACTION = re.compile(
    r"(?:gửi\s+khiếu\s+nại|tạo\s+ticket|khiếu\s+nại\s+ngay|đòi\s+tiền\s+ngay|yêu\s+cầu\s+hoàn\s+tiền)",
    re.IGNORECASE,
)


def clear_explain_cache() -> None:
    """Clear in-memory Branch 1 cache (useful for testing)."""
    _EXPLAIN_CACHE.clear()


def _cache_put(key: tuple[str, str, str, str, int], value: ExplainResponse) -> None:
    if value.fallbackUsed:
        # Never cache transient fallback responses
        return
    _EXPLAIN_CACHE[key] = value
    _EXPLAIN_CACHE.move_to_end(key)
    while len(_EXPLAIN_CACHE) > MAX_EXPLAIN_CACHE_SIZE:
        _EXPLAIN_CACHE.popitem(last=False)


def _resolve_sqlite_path() -> Path:
    env_path = os.getenv("SQLITE_DB_PATH") or os.getenv("SOURCE_DB_PATH")
    return Path(env_path).expanduser() if env_path else DEFAULT_SQLITE_PATH


def _format_vnd(amount: int) -> str:
    sign = "-" if amount < 0 else ""
    return f"{sign}{abs(amount):,}".replace(",", ".") + "đ"


def _format_date_vn(iso_date: str | None) -> str:
    if not iso_date:
        return "hạn quyết toán"
    parts = iso_date.split("-")
    if len(parts) == 3 and len(parts[0]) == 4:
        return f"{parts[2]}/{parts[1]}/{parts[0]}"
    return iso_date


def _extract_canonical_evidence_refs(req: ExplainRequest) -> list[str]:
    ev = req.evidenceRecords
    refs: list[str] = [req.orderId]
    if ev.orderId and ev.orderId != req.orderId:
        refs.append(ev.orderId)
    if ev.contractId:
        refs.append(ev.contractId)
    refs.extend(ev.paymentIds)
    refs.extend(ev.settlementIds)
    refs.extend(ev.bankStatementIds)
    refs.extend(ev.shipmentIds)
    refs.extend(ev.refundIds)
    refs.extend(ev.glJournalIds)
    refs.extend(ev.ticketIds)
    seen: set[str] = set()
    ordered: list[str] = []
    for item in refs:
        if item and item not in seen:
            seen.add(item)
            ordered.append(item)
    return ordered


def _default_required_attachments(req: ExplainRequest) -> list[str]:
    """Deterministic checklist of attachments based on rootCauseCode and evidenceRecords."""
    if req.isInTransit or req.rootCauseCode in ("IN_TRANSIT", "NONE"):
        return []
    ev = req.evidenceRecords
    items: list[str] = []
    if ev.contractId:
        items.append(f"Hợp đồng / biểu phí áp dụng ({ev.contractId})")
    if ev.paymentIds:
        items.append(f"Lịch sử giao dịch cổng thanh toán ({', '.join(ev.paymentIds)})")
    if ev.shipmentIds:
        items.append(f"Biên bản giao hàng / mã vận đơn ({', '.join(ev.shipmentIds)})")
    if ev.settlementIds or ev.bankStatementIds:
        refs = [*ev.settlementIds, *ev.bankStatementIds]
        items.append(f"Bảng kê quyết toán & sao kê ngân hàng ({', '.join(refs)})")
    if ev.glJournalIds and req.changesBooks:
        items.append(f"Phiếu đề xuất bút toán điều chỉnh sổ ({', '.join(ev.glJournalIds)})")
    return items or [f"Hồ sơ đối soát đơn hàng {req.orderId}"]


def _verify_vnd_numbers_grounded(output_text: str, req: ExplainRequest) -> None:
    """Post-flight Zero-Arithmetic check: every VND amount in LLM text must be grounded in req."""
    allowed: set[int] = {0, 1_000_000}
    candidates = [
        req.openExposureVnd,
        req.gmvVnd,
        req.customerPayableVnd,
        req.contractualNetVnd,
        req.actualSettledVnd,
        req.feeBookedVnd,
        req.contractualFeeVnd,
        req.feeDiffVnd,
        req.grossRefundVnd,
    ]
    for val in candidates:
        if val is not None:
            allowed.add(abs(val))
    for t in req.opsTickets:
        if t.amountClaimedVnd is not None:
            allowed.add(abs(t.amountClaimedVnd))
    # Ground deterministic Engine figures embedded in contractInfo, maskedEvidenceSummary & opsTickets
    ctx_texts: list[str] = [req.contractInfo, req.evidenceRecords.maskedEvidenceSummary]
    for t in req.opsTickets:
        ctx_texts.extend([t.symptom, t.latestNote])
    for ctx_text in ctx_texts:
        if ctx_text:
            for m in _RE_PLAIN_INT.finditer(ctx_text):
                raw_digits = m.group(1).replace(".", "")
                if len(raw_digits) <= 12:
                    allowed.add(int(raw_digits))
    # Derived deterministic differences already implied by input pairs (e.g. gross - net fee)
    if req.customerPayableVnd and req.contractualNetVnd is not None:
        allowed.add(abs(req.customerPayableVnd - req.contractualNetVnd))
    if req.customerPayableVnd and req.openExposureVnd:
        allowed.add(abs(req.customerPayableVnd - abs(req.openExposureVnd)))
    if req.gmvVnd and req.contractualNetVnd is not None:
        allowed.add(abs(req.gmvVnd - req.contractualNetVnd))
    if req.contractualNetVnd is not None and req.actualSettledVnd:
        allowed.add(abs(req.contractualNetVnd - req.actualSettledVnd))

    for match in _RE_VND_AMOUNT.finditer(output_text):
        num = int(match.group(1).replace(".", ""))
        if num not in allowed:
            raise ValueError(f"Ungrounded VND amount in LLM output: {num}")


def build_deterministic_explain_fallback(req: ExplainRequest, latency_ms: float = 0.0) -> ExplainResponse:
    """Deterministic Zero-Arithmetic & Zero-PII fallback when Gemini times out, errors, or violates guardrails."""
    safe_req = ExplainRequest.model_validate(mask_pii(req.model_dump()))
    refs = _extract_canonical_evidence_refs(safe_req)
    refs_str = ", ".join(refs)
    exposure_str = _format_vnd(safe_req.openExposureVnd)
    is_owner = safe_req.viewMode == "owner"

    if safe_req.rootCauseCode == "NONE" and not safe_req.isException and safe_req.openExposureVnd == 0:
        cause_vi = f"Đơn {safe_req.orderId} ({refs_str}) đã đối soát khớp hoàn toàn, không phát sinh chênh lệch (0đ)."
        proposal_vi = "Không cần hành động — đơn hàng đã hoàn tất đối soát."
        draft_text = f"[KHỚP — NONE] Đơn {safe_req.orderId} đã đối soát khớp hoàn toàn, không cần tạo hồ sơ."
        proposal_status: Literal["PROPOSED", "NO_ACTION"] = "NO_ACTION"
    elif safe_req.isInTransit or safe_req.rootCauseCode == "IN_TRANSIT":
        deadline_vn = _format_date_vn(safe_req.graceDeadline or safe_req.expectedPayoutDate)
        cause_vi = (
            f"Đơn {safe_req.orderId} ({refs_str}) đang trong hạn chờ đối tác quyết toán tiền thu hộ COD, chưa phát sinh thất thoát (0đ)."
            if is_owner
            else f"Đơn {safe_req.orderId} thuộc nhóm IN_TRANSIT (chứng từ {refs_str}); tại mốc đối soát còn trong hạn quyết toán đến hết {deadline_vn} (+1 ngày làm việc ân hạn), openExposureVnd = 0đ."
        )
        proposal_vi = (
            f"Không hành động / Chưa cần khiếu nại — chờ đến hết ngày {deadline_vn} (+1 ngày ân hạn)."
        )
        draft_text = (
            f"[KHÓA — IN_TRANSIT] Chưa đến hạn khiếu nại cho đơn {safe_req.orderId}. "
            f"Chỉ theo dõi đến hết ngày {deadline_vn} (+1 ngày ân hạn)."
        )
        proposal_status: Literal["PROPOSED", "NO_ACTION"] = "NO_ACTION"
    elif safe_req.openExposureVnd < 0:
        gross_str = _format_vnd(safe_req.customerPayableVnd or abs(safe_req.openExposureVnd))
        net_abs_str = _format_vnd(abs(safe_req.openExposureVnd))
        cause_vi = (
            f"Ưu tiên số 1 (Tiền khách hàng): Đơn {safe_req.orderId} ({refs_str}) bị thu trùng, shop đang giữ thừa {net_abs_str} tiền net (từ giao dịch gốc {gross_str}) của khách [BUYER_NAME_MASKED]."
            if is_owner
            else f"Ưu tiên số 1 (P1 Customer-Money-First): Đơn {safe_req.orderId} phát sinh {safe_req.rootCauseCode} với openExposureVnd = {exposure_str} (tiền net nhận thừa so với giao dịch gốc {gross_str}) qua chứng từ {refs_str}."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp): Xác nhận hồ sơ hoàn/void giao dịch trùng {gross_str} (tiền net {net_abs_str}) cho khách trong 24 giờ (Propose-Only)."
            if is_owner
            else f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp Maker-Checker): Ghi nhận tạm giữ TK 3388 (Phải trả khác) số tiền {net_abs_str} và trình duyệt hoàn/void giao dịch trùng (tổng hoàn khách {gross_str}) trong 24 giờ (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề nghị hoàn/void giao dịch trùng cho đơn {safe_req.orderId} "
            f"(Chứng từ: {refs_str}). Khách: [BUYER_NAME_MASKED] • Số tiền net nhận thừa: {net_abs_str} (giao dịch gốc {gross_str}) • STK: [ACCOUNT_MASKED]."
        )
        proposal_status = "PROPOSED"
    elif safe_req.openExposureVnd == 0 and safe_req.isException:
        cause_vi = (
            f"Đơn {safe_req.orderId} ({refs_str}) không bị mất tiền (0đ), cổng thanh toán đã chuyển đủ tiền theo biểu phí mới — chỉ lệch ghi nhận sổ nội bộ."
            if is_owner
            else f"Đơn {safe_req.orderId} phát sinh {safe_req.rootCauseCode} (openExposureVnd = 0đ, isException = true, chứng từ {refs_str}): cổng thanh toán đã trả đủ theo biểu phí hiệu lực, chỉ lệch hạch toán chi phí trên sổ."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp): Không khiếu nại cổng thanh toán, chỉ xác nhận cập nhật lại sổ theo dõi (Propose-Only)."
            if is_owner
            else f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp Maker-Checker, changesBooks = true): Không khiếu nại cổng; lập bút toán điều chỉnh sổ (Nợ 642 / Có 131) theo chứng từ {refs_str} (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề xuất điều chỉnh sổ nội bộ cho đơn {safe_req.orderId} "
            f"(Chứng từ: {refs_str}, không khiếu nại cổng thanh toán)."
        )
        proposal_status = "PROPOSED"
    else:
        deadline_vn = _format_date_vn(safe_req.graceDeadline or safe_req.expectedPayoutDate)
        cause_vi = (
            f"Đơn {safe_req.orderId} ({refs_str}) đã quá hạn đối soát kể từ {deadline_vn} với số tiền còn thiếu {exposure_str}."
            if is_owner
            else f"Đơn {safe_req.orderId} phát sinh {safe_req.rootCauseCode} (chứng từ {refs_str}), quá hạn kể từ {deadline_vn} với openExposureVnd = {exposure_str}."
        )
        proposal_vi = (
            f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp): Gửi hồ sơ nhắc đối tác đối soát và thanh toán {exposure_str} (Propose-Only)."
            if is_owner
            else f"Đề xuất chờ duyệt ({safe_req.approvalRequiredLevels} cấp): Theo dõi công nợ phải thu (TK 131/138) và gửi hồ sơ yêu cầu đối tác thanh toán {exposure_str} (Propose-Only)."
        )
        draft_text = (
            f"[DRAFT - CHỜ DUYỆT] Đề nghị đối soát và thanh toán khoản quá hạn {exposure_str} kể từ {deadline_vn} cho đơn {safe_req.orderId} "
            f"(Chứng từ: {refs_str}). Khách: [BUYER_NAME_MASKED] • STK nhận: [ACCOUNT_MASKED]."
        )
        proposal_status = "PROPOSED"

    response = ExplainResponse(
        orderId=safe_req.orderId,
        merchantId=safe_req.merchantId,
        viewMode=safe_req.viewMode,
        rootCauseCode=safe_req.rootCauseCode,
        priorityTier=safe_req.priorityTier,
        openExposureVnd=safe_req.openExposureVnd,
        expectedPayoutDate=safe_req.expectedPayoutDate,
        graceDeadline=safe_req.graceDeadline,
        isInTransit=safe_req.isInTransit,
        approvalRequiredLevels=safe_req.approvalRequiredLevels,
        changesBooks=safe_req.changesBooks,
        proposalStatus=proposal_status,
        causeVi=cause_vi,
        proposalVi=proposal_vi,
        draftText=draft_text,
        evidenceRefs=refs,
        requiredAttachments=_default_required_attachments(safe_req),
        modelUsed="deterministic-fallback",
        cached=False,
        fallbackUsed=True,
        latencyMs=latency_ms,
    )
    assert_zero_pii(response.model_dump())
    return response


def explain_order(req: ExplainRequest, use_cache: bool = True) -> ExplainResponse:
    """Branch 1 (FAST): Zero-PII, Zero-Arithmetic explanation + 1-click Propose-Only draft."""
    cache_key = (req.merchantId, req.orderId, req.viewMode, req.rootCauseCode, req.openExposureVnd)
    if use_cache and cache_key in _EXPLAIN_CACHE:
        _EXPLAIN_CACHE.move_to_end(cache_key)
        hit = _EXPLAIN_CACHE[cache_key]
        return hit.model_copy(update={"cached": True, "latencyMs": 0.1})

    # Fail-closed Zero-PII check before leaving process
    raw_dict = req.model_dump()
    safe_dict = mask_pii(raw_dict)
    assert_zero_pii(safe_dict)
    safe_req = ExplainRequest.model_validate(safe_dict)

    load_dotenv(REPO_ROOT / ".env")
    load_dotenv(AI_DIR / ".env")
    api_key = os.getenv("GEMINI_API_KEY")

    canonical_refs = _extract_canonical_evidence_refs(safe_req)
    is_in_transit = safe_req.isInTransit or safe_req.rootCauseCode == "IN_TRANSIT"
    is_no_action = is_in_transit or (safe_req.rootCauseCode == "NONE" and not safe_req.isException)
    proposal_status: Literal["PROPOSED", "NO_ACTION"] = "NO_ACTION" if is_no_action else "PROPOSED"

    if not api_key or api_key == "your_gemini_api_key_here":
        return build_deterministic_explain_fallback(safe_req, latency_ms=0.5)

    model_name = MODEL_TIERS["FAST"]
    system_instruction = (
        BRANCH1_OWNER_INSTRUCTION if safe_req.viewMode == "owner" else BRANCH1_ACCOUNTANT_INSTRUCTION
    )
    prompt = build_branch1_explain_prompt(
        json.dumps(safe_dict, ensure_ascii=False),
        view_mode=safe_req.viewMode,
    )

    t0 = time.perf_counter()
    try:
        # Disable SDK auto-retry (attempts=1) & enforce strict 15s timeout for FAST tier
        client = genai.Client(
            api_key=api_key,
            http_options={
                "timeout": FAST_TIMEOUT_MS,
                "retry_options": {"attempts": 1},
            },
        )
        interaction = client.interactions.create(
            model=model_name,
            system_instruction=system_instruction,
            input=prompt,
            generation_config={"temperature": BRANCH1_TEMPERATURE},
            response_format={
                "type": "text",
                "mime_type": "application/json",
                "schema": LlmExplainOutput.model_json_schema(),
            },
            store=False,
            timeout=FAST_TIMEOUT_SECONDS,
        )
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        parsed = LlmExplainOutput.model_validate_json(interaction.output_text)

        # Post-validation 1: Zero-PII on LLM output (allow exact verified numeric channelOrderRef already preserved in input)
        pii_check_payload = parsed.model_dump()
        safe_chan_ref = (safe_req.evidenceRecords.channelOrderRef or "").strip()
        if safe_chan_ref and re.fullmatch(r"\d{10,20}", safe_chan_ref):
            pii_check_payload = {
                k: (v.replace(safe_chan_ref, "[ORDER_REF_OK]") if isinstance(v, str) else v)
                for k, v in pii_check_payload.items()
            }
        assert_zero_pii(pii_check_payload)

        combined = f"{parsed.cause_vi} {parsed.proposal_vi} {parsed.draft_text}"

        # Post-validation 1B: Zero-Arithmetic VND grounding check
        _verify_vnd_numbers_grounded(combined, safe_req)

        # Post-validation 2: Owner mode must not leak accounting codes
        if safe_req.viewMode == "owner":
            if _RE_OWNER_FORBIDDEN_ACCOUNTS.search(combined):
                raise ValueError("Owner mode output leaked accounting account code")

        # Post-validation 3: Lock IN_TRANSIT draft & verify proposalVi does not suggest disputing
        proposal_vi = parsed.proposal_vi
        draft_text = parsed.draft_text
        if is_in_transit:
            if _RE_IN_TRANSIT_FORBIDDEN_ACTION.search(proposal_vi):
                raise ValueError("IN_TRANSIT proposalVi suggested prohibited dispute/ticket action")
            deadline_vn = _format_date_vn(safe_req.graceDeadline or safe_req.expectedPayoutDate)
            draft_text = (
                f"[KHÓA — IN_TRANSIT] Chưa đến hạn khiếu nại cho đơn {safe_req.orderId}. "
                f"Chỉ theo dõi đến hết ngày {deadline_vn} (+1 ngày ân hạn)."
            )

        # Ground evidence_refs strictly to canonical Engine evidenceRecords, always keeping orderId first
        filtered_refs = [r for r in parsed.evidence_refs if r in canonical_refs and r != safe_req.orderId]
        grounded_refs = [safe_req.orderId, *dict.fromkeys(filtered_refs)]
        if len(grounded_refs) == 1:
            grounded_refs = canonical_refs

        response = ExplainResponse(
            orderId=safe_req.orderId,
            merchantId=safe_req.merchantId,
            viewMode=safe_req.viewMode,
            rootCauseCode=safe_req.rootCauseCode,
            priorityTier=safe_req.priorityTier,
            openExposureVnd=safe_req.openExposureVnd,
            expectedPayoutDate=safe_req.expectedPayoutDate,
            graceDeadline=safe_req.graceDeadline,
            isInTransit=is_in_transit,
            approvalRequiredLevels=safe_req.approvalRequiredLevels,
            changesBooks=safe_req.changesBooks,
            proposalStatus=proposal_status,
            causeVi=parsed.cause_vi,
            proposalVi=proposal_vi,
            draftText=draft_text,
            evidenceRefs=grounded_refs,
            requiredAttachments=parsed.required_attachments or _default_required_attachments(safe_req),
            modelUsed=model_name,
            cached=False,
            fallbackUsed=False,
            latencyMs=elapsed_ms,
        )
    except Exception:
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        response = build_deterministic_explain_fallback(safe_req, latency_ms=elapsed_ms)

    if use_cache:
        _cache_put(cache_key, response)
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
            "gmv_vnd": 931000,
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

    client = genai.Client(
        api_key=api_key,
        http_options={"timeout": DEFAULT_TIMEOUT_MS, "retry_options": {"attempts": 1}},
    )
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
