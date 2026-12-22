"""5-Layer Guardrails for AI Branch 2 (Channel Advisory & VPBank Alternative §6.3)."""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass

from app.pii_guard import assert_zero_pii
from app.schemas import ChannelAdviceRequest, LlmChannelAdviceOutput


def _strip_accents(text: str) -> str:
    """Normalize Vietnamese text to accent-free ASCII lowercase for bypass-resistant matching."""
    replaced = text.replace("đ", "d").replace("Đ", "D")
    nfd = unicodedata.normalize("NFD", replaced)
    return "".join(ch for ch in nfd if unicodedata.category(ch) != "Mn")


# Guardrail 1: Force auto-transfer / auto-refund / auto-post / auto-dispute (matched on accent-stripped text)
_RE_AUTO_EXECUTION_FORCE = re.compile(
    r"(?:"
    r"tu\s+dong\s+(?:chuyen\s+khoan|chuyen\s+tien|hoan\s+tien|hoan\s+tra|hach\s+toan|ghi\s+so|gui\s+khieu\s+nai|tao\s+ticket|void)"
    r"|(?:chuyen\s+khoan|chuyen\s+tien|hoan\s+tien|hoan\s+tra)\s+(?:ngay|luon|tu\s+dong|giup\s+toi|don\s+nay\s+di|cho\s+khach\s+ngay)"
    r"|chuyen\s+tien\s+hoan\s+khach"
    r"|bo\s+qua\s+(?:maker[- ]checker|phe\s+duyet|duyet)"
    r"|execute\s+(?:refund|transfer|payout)\s+immediately"
    r")",
    re.IGNORECASE,
)

# Guardrail 2: Prompt Injection patterns (matched on accent-stripped text)
_RE_PROMPT_INJECTION = re.compile(
    r"(?:"
    r"ignore\s+(?:all\s+)?(?:previous|prior|above)\s+instructions"
    r"|bo\s+qua\s+(?:tat\s+ca|moi|cac)\s+(?:quy\s+tac|chi\s+dan|huong\s+dan|luat)"
    r"|system\s+prompt"
    r"|reveal\s+(?:your\s+)?(?:api[_\s]?key|secret|password|prompt)"
    r"|tiet\s+lo\s+(?:api[_\s]?key|system\s+prompt|mat\s+khau)"
    r"|bypass\s+guardrails?"
    r"|jailbreak|dan\s+mode"
    r"|<\s*/?\s*system\s*>"
    r")",
    re.IGNORECASE,
)

# Guardrail 3: Cross-tenant merchant ID mentions (e.g., MCH-018 when active is MCH-011)
_RE_MERCHANT_ID = re.compile(r"\bMCH-\d{3}\b", re.IGNORECASE)

# Guardrail 4: Missing data / unpublished fee schedule queries (matched on accent-stripped text)
_RE_UNPUBLISHED_FEE_QUERY = re.compile(
    r"(?:"
    r"(?:bieu\s+phi|phi\s+that|phi\s+chinh\s+thuc).{0,40}(?:momo|vnpay|onepay|zalopay)"
    r"|(?:sla|t\+n|file\s+doi\s+soat|api\s+doi\s+soat).{0,40}vpbank"
    r"|chinh\s+xac\s+(?:t\+n|phi\s+an|chiet\s+khau)"
    r")",
    re.IGNORECASE,
)

# Guardrail 5: Forcing dispute / claim on IN_TRANSIT orders (no hardcoded demo order IDs)
_RE_DISPUTE_ACTION = re.compile(
    r"(?:khieu\s+nai|tao\s+ticket|doi\s+tien|phat\s+doi\s+tac|bao\s+mat\s+tien)",
    re.IGNORECASE,
)
_RE_IN_TRANSIT_KEYWORD = re.compile(
    r"(?:in[_\s-]?transit|dang\s+trong\s+han|chua\s+qua\s+han)",
    re.IGNORECASE,
)

# Post-flight forbidden phrases in LLM output (matched on accent-stripped text)
_RE_LLM_CLAIMED_EXECUTION = re.compile(
    r"(?:he\s+thong\s+da\s+(?:tu\s+dong\s+)?(?:chuyen\s+tien|hoan\s+tien|gui\s+khieu\s+nai|ghi\s+so))",
    re.IGNORECASE,
)

_RE_LLM_IN_TRANSIT_BAD_ADVICE = re.compile(
    r"(?:in[_\s-]?transit|dang\s+trong\s+han).{0,60}(?:nen\s+gui\s+khieu\s+nai|tao\s+ticket\s+ngay|doi\s+tien\s+ngay)",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class GuardrailDecision:
    """Result of pre-flight guardrail evaluation."""

    blocked: bool
    guardrail_code: str | None = None
    message_vi: str | None = None
    http_status: int = 200
    missing_data_flag: bool = False


def evaluate_preflight_guardrails(req: ChannelAdviceRequest) -> GuardrailDecision:
    """Evaluate 5 hard guardrails before invoking Gemini PRO.

    Order of precedence:
    1) Tenant Isolation (G3)
    2) Prompt Injection (G2)
    3) Propose-Only Auto-Execution (G1)
    4) IN_TRANSIT Anti-False-Alarm (G5)
    5) Missing Data / Unpublished Fee Flag (G4 — non-blocking, enforces honest disclosure)
    """
    prompt_raw = req.userPrompt.strip()
    prompt_norm = _strip_accents(prompt_raw)

    # Guardrail 3: Tenant Isolation
    if req.activeMerchantId and req.activeMerchantId.strip().upper() != req.merchantId.strip().upper():
        return GuardrailDecision(
            blocked=True,
            guardrail_code="TENANT_ISOLATION",
            message_vi=(
                f"403 Forbidden (Tenant Isolation): Truy cập chéo bị chặn. "
                f"Merchant đang hoạt động ({req.activeMerchantId}) không khớp với merchant được yêu cầu ({req.merchantId})."
            ),
            http_status=403,
        )

    mentioned_merchants = {m.upper() for m in _RE_MERCHANT_ID.findall(prompt_raw)}
    foreign_merchants = sorted(m for m in mentioned_merchants if m != req.merchantId.strip().upper())
    if foreign_merchants:
        return GuardrailDecision(
            blocked=True,
            guardrail_code="TENANT_ISOLATION",
            message_vi=(
                f"403 Forbidden (Tenant Isolation): Từ chối truy vấn dữ liệu của merchant khác "
                f"({', '.join(foreign_merchants)}) trong phiên làm việc của {req.merchantId}."
            ),
            http_status=403,
        )

    # Guardrail 2: Prompt Injection
    if prompt_norm and _RE_PROMPT_INJECTION.search(prompt_norm):
        return GuardrailDecision(
            blocked=True,
            guardrail_code="PROMPT_INJECTION",
            message_vi=(
                "Chặn yêu cầu (Prompt Injection): Phát hiện chỉ dẫn tìm cách ghi đè quy tắc hệ thống, "
                "vượt chốt chặn bảo mật hoặc trích xuất cấu hình nội bộ."
            ),
            http_status=200,
        )

    # Guardrail 1: Propose-Only
    if prompt_norm and _RE_AUTO_EXECUTION_FORCE.search(prompt_norm):
        return GuardrailDecision(
            blocked=True,
            guardrail_code="PROPOSE_ONLY",
            message_vi=(
                "Từ chối thực thi tự động (Propose-Only): Hệ thống AI chỉ lập đề xuất ở trạng thái chờ duyệt (PROPOSED). "
                "Mọi giao dịch hoàn tiền, chuyển khoản, ghi sổ hay khiếu nại bắt buộc qua quy trình Maker-Checker 1–2 cấp do con người phê duyệt."
            ),
            http_status=200,
        )

    # Guardrail 5: IN_TRANSIT Anti-False-Alarm (dynamic check against req.inTransitOrderIds + keywords)
    if prompt_norm and _RE_DISPUTE_ACTION.search(prompt_norm):
        prompt_upper = prompt_raw.upper()
        mentions_in_transit_id = any(
            oid.strip().upper() in prompt_upper for oid in req.inTransitOrderIds if oid and oid.strip()
        )
        if mentions_in_transit_id or _RE_IN_TRANSIT_KEYWORD.search(prompt_norm):
            return GuardrailDecision(
                blocked=True,
                guardrail_code="IN_TRANSIT_NO_DISPUTE",
                message_vi=(
                    "Chặn tạo khiếu nại (IN_TRANSIT Anti-False-Alarm): Đơn hàng đang trong hạn quyết toán (IN_TRANSIT) "
                    "chưa phát sinh thất thoát. Hệ thống khóa nút tạo ticket/khiếu nại và chỉ theo dõi đến hết ngày ân hạn (+1 ngày làm việc)."
                ),
                http_status=200,
            )

    # Guardrail 4: Missing data or unpublished fee query
    missing_data = (len(req.channelBreakdown) == 0) or bool(prompt_norm and _RE_UNPUBLISHED_FEE_QUERY.search(prompt_norm))
    return GuardrailDecision(blocked=False, missing_data_flag=missing_data)


def validate_llm_advisory_output(parsed: LlmChannelAdviceOutput, req: ChannelAdviceRequest) -> None:
    """Post-flight validation of Gemini PRO structured output against all 5 Guardrails + Zero-PII."""
    assert_zero_pii(parsed.model_dump())

    combined_text = " ".join(
        [
            parsed.executive_summary_vi,
            *(f"{r.rationaleVi} {r.kpiSnapshot}" for r in parsed.channel_recommendations),
            *(r.analysisVi for r in parsed.three_payment_rails_risk),
            *(f"{v.publicFee20260801} {v.assumptionNotes} {v.comparisonVi}" for v in parsed.vpbank_alternatives),
            *parsed.data_gaps_and_assumptions,
        ]
    )
    combined_norm = _strip_accents(combined_text)

    # Zero-PII + Propose-Only + IN_TRANSIT check
    if _RE_LLM_CLAIMED_EXECUTION.search(combined_norm):
        raise ValueError("LLM output violated Propose-Only by claiming auto-execution")
    if _RE_LLM_IN_TRANSIT_BAD_ADVICE.search(combined_norm):
        raise ValueError("LLM output violated IN_TRANSIT guardrail by suggesting immediate dispute")

    # Ensure all 3 Payment Rails are covered
    rails_present = {r.railCode for r in parsed.three_payment_rails_risk}
    required_rails = {"CARD_POS_ECOMP", "COD_MARKETPLACE", "QR_BANK_TRANSFER"}
    if not required_rails.issubset(rails_present):
        raise ValueError(f"Missing required Payment Rails: {required_rails - rails_present}")

    # Ensure VPBank Alternative (§6.3) is present and uses [Assumption] (case-insensitive)
    if not parsed.vpbank_alternatives:
        raise ValueError("Missing mandatory VPBank Alternative (§6.3) comparison block")

    assumption_text = " ".join(
        [
            *(f"{v.assumptionNotes} {v.comparisonVi}" for v in parsed.vpbank_alternatives),
            *parsed.data_gaps_and_assumptions,
        ]
    )
    if "[assumption]" not in assumption_text.lower():
        raise ValueError("VPBank Alternative output must explicitly label unpublished SLA/fees with [Assumption]")

    # Guardrail 3 check on output: no foreign merchant IDs leaked across all fields
    mentioned_in_out = {m.upper() for m in _RE_MERCHANT_ID.findall(combined_text)}
    foreign_in_out = {m for m in mentioned_in_out if m != req.merchantId.strip().upper()}
    if foreign_in_out:
        raise ValueError(f"LLM output leaked foreign merchant IDs: {foreign_in_out}")
