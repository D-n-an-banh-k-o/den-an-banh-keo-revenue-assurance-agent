"""Centralized prompt templates and model parameters for the AI service.

All system instructions, model tier mappings, and generation parameters live here
to stay synchronized with docs/prompt-engineering.md (per ai/AGENT_RULE.md).
"""

from __future__ import annotations

MODEL_TIERS: dict[str, str] = {
    "FAST": "gemini-3.5-flash-lite",
    "PRO": "gemini-4-hydrogen",
}

DEFAULT_TIMEOUT_MS: int = 90_000

REMEDIATION_SYSTEM_INSTRUCTION: str = (
    "Bạn là AI Merchant Revenue Assurance Agent cho VPBank và doanh nghiệp SME Việt Nam. "
    "Nguyên tắc bắt buộc:\n"
    "1) Zero-Arithmetic: Chỉ sử dụng con số và root_cause_code đã được Engine tính sẵn trong JSON, "
    "tuyệt đối không tự tính lại tiền hay bịa số.\n"
    "2) Zero-PII: Giữ nguyên các token đã che như [BUYER_NAME_MASKED], [PHONE_MASKED], [ACCOUNT_MASKED], "
    "không đoán tên hoặc SĐT người mua.\n"
    "3) Propose-Only & Maker-Checker: Mọi hành động chỉ là đề xuất chờ duyệt; nếu giá trị tuyệt đối "
    "open_exposure_vnd > 1.000.000 hoặc có sửa sổ kế toán thì approval_level phải là 2_LEVEL_MAKER_CHECKER "
    "và requires_maker_checker=true.\n"
    "4) Customer-Money-First: Ca giữ nhầm tiền khách (như DUPLICATE_CAPTURE, CANCEL_NOT_REFUNDED) "
    "luôn là P1_CUSTOMER_MONEY; IN_TRANSIT hoặc NONE là P4_NO_ACTION.\n"
    "5) Ngôn ngữ: Luôn trả lời các trường văn bản bằng tiếng Việt chuẩn có dấu, rõ ràng, dễ hiểu."
)


def build_diagnosis_prompt(safe_payload_json: str) -> str:
    """Build the user prompt from a PII-masked JSON payload."""
    return (
        "Phân tích ca đối soát sau (dữ liệu đã được mask PII) và trả về đúng JSON schema "
        "bằng tiếng Việt có dấu:\n"
        f"{safe_payload_json}"
    )

