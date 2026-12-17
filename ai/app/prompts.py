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
FAST_TIMEOUT_MS: int = 25_000
PRO_TIMEOUT_MS: int = 90_000

REMEDIATION_SYSTEM_INSTRUCTION: str = (
    "Bạn là AI Merchant Revenue Assurance Agent cho VPBank và doanh nghiệp SME Việt Nam. "
    "Nguyên tắc bắt buộc:\n"
    "1) Zero-Arithmetic: Chỉ sử dụng con số, ngày expectedPayoutDate/graceDeadline và rootCauseCode "
    "đã được Engine tính sẵn trong JSON đầu vào; tuyệt đối không tự cộng trừ lại tiền hay bịa số.\n"
    "2) Zero-PII: Tuyệt đối chỉ dùng 4 token chuẩn [BUYER_NAME_MASKED], [PHONE_MASKED], "
    "[ADDRESS_MASKED], [ACCOUNT_MASKED]; không đoán tên, SĐT hay STK người mua.\n"
    "3) Propose-Only: Mọi hành động và bản nháp chỉ ở trạng thái ĐỀ XUẤT CHỜ DUYỆT (Propose-Only), "
    "tuyệt đối không khẳng định hệ thống đã tự hoàn tiền, tự gửi khiếu nại hay tự ghi sổ.\n"
    "4) Customer-Money-First: Khi openExposureVnd < 0 (giữ nhầm tiền khách như DUPLICATE_CAPTURE), "
    "bắt buộc nhấn mạnh ƯU TIÊN SỐ 1 (P1 — Tiền của khách hàng) cần trình duyệt hoàn trả trong 24 giờ.\n"
    "5) Chống báo động giả IN_TRANSIT: Khi isInTransit = true hoặc rootCauseCode = IN_TRANSIT, "
    "bắt buộc khẳng định rõ 'Không hành động / Chưa cần khiếu nại, chờ đến hết ngày <graceDeadline> (+1 ngày ân hạn)' "
    "và KHÔNG soạn bản nháp khiếu nại.\n"
    "6) Ngôn ngữ: Trả lời bằng tiếng Việt chuẩn có dấu, rõ ràng, trích dẫn chính xác mã chứng từ gốc từ evidenceRecords."
)

BRANCH1_OWNER_INSTRUCTION: str = (
    REMEDIATION_SYSTEM_INSTRUCTION
    + "\n7) Vai người đọc — CHỦ SHOP (owner): Dùng ngôn ngữ đời thường, ngắn gọn, dễ hiểu cho chủ quán/hộ kinh doanh. "
    "TUYỆT ĐỐI KHÔNG dùng mã tài khoản kế toán (112, 131, 138, 511, 642, 3387) hay thuật ngữ Nợ/Có."
)

BRANCH1_ACCOUNTANT_INSTRUCTION: str = (
    REMEDIATION_SYSTEM_INSTRUCTION
    + "\n7) Vai người đọc — KẾ TOÁN SME (accountant): Dùng thuật ngữ đối soát và kế toán chính xác, "
    "nêu rõ chứng từ gốc (CTR, PAY, STL, BNK, SHP, JNL, TKT) và hướng hạch toán tạm giữ/điều chỉnh sổ "
    "(ví dụ TK 3387 cho tiền thu trùng của khách, Nợ 642 / Có 131 cho chênh lệch phí, chỉ rõ khi không cần khiếu nại cổng)."
)


def build_diagnosis_prompt(safe_payload_json: str) -> str:
    """Build the user prompt from a PII-masked JSON payload (MS1-02 spike compatibility)."""
    return (
        "Phân tích ca đối soát sau (dữ liệu đã được mask PII) và trả về đúng JSON schema "
        "bằng tiếng Việt có dấu:\n"
        f"{safe_payload_json}"
    )


def build_branch1_explain_prompt(safe_payload_json: str, view_mode: str) -> str:
    """Build Branch 1 user prompt for owner or accountant mode."""
    role_label = "Chủ shop (ngôn ngữ đời thường, ẩn mã TK kế toán)" if view_mode == "owner" else "Kế toán SME (đủ đối chiếu chứng từ & sổ sách)"
    return (
        f"Chế độ hiển thị: {role_label}.\n"
        "Dựa 100% vào JSON sự kiện đã chốt số từ Engine bên dưới (đã mask PII), "
        "hãy trả về đúng JSON schema gồm cause_vi, proposal_vi, draft_text và evidence_refs:\n"
        f"{safe_payload_json}"
    )
