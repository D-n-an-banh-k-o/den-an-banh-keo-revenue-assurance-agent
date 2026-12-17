"""Pydantic request/response schemas for AI Service (aligned with Spring Boot MS3-01 DTOs)."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field


class EvidenceRecordsInput(BaseModel):
    """Mirrors com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto."""

    orderId: str
    merchantId: str
    channelOrderRef: str = ""
    providerCode: str = ""
    methodCode: str = ""
    contractId: str = ""
    paymentIds: list[str] = Field(default_factory=list)
    settlementIds: list[str] = Field(default_factory=list)
    bankStatementIds: list[str] = Field(default_factory=list)
    shipmentIds: list[str] = Field(default_factory=list)
    refundIds: list[str] = Field(default_factory=list)
    arOrderId: str = ""
    glJournalIds: list[str] = Field(default_factory=list)
    ticketIds: list[str] = Field(default_factory=list)
    piiMasked: bool = True
    buyerNameMasked: str = "[BUYER_NAME_MASKED]"
    buyerPhoneMasked: str = "[PHONE_MASKED]"
    shipAddressMasked: str = "[ADDRESS_MASKED]"
    accountMasked: str = "[ACCOUNT_MASKED]"
    maskedEvidenceSummary: str = ""


class ExplainRequest(BaseModel):
    """Input sent from Spring Boot (:8080) to POST /internal/explain."""

    orderId: str
    merchantId: str
    merchantName: str = ""
    viewMode: Literal["owner", "accountant"] = "accountant"
    rootCauseCode: str
    rootCauseLabelVi: str = ""
    priorityTier: Literal["P1", "P2", "P3", "P4"] = "P2"
    openExposureVnd: int
    gmvVnd: int = 0
    customerPayableVnd: int = 0
    contractualNetVnd: int | None = None
    actualSettledVnd: int = 0
    expectedPayoutDate: str | None = None
    graceDeadline: str | None = None
    graceNote: str | None = None
    isInTransit: bool = False
    isException: bool = True
    approvalRequiredLevels: Literal[0, 1, 2] = 1
    changesBooks: bool = False
    contractInfo: str = ""
    ownerTeamAndSla: str = ""
    evidenceRecords: EvidenceRecordsInput


class LlmExplainOutput(BaseModel):
    """Strict Structured JSON returned by Gemini FAST for Branch 1."""

    cause_vi: str = Field(
        description="Giải thích ngắn gọn 1-2 câu nguyên nhân gốc bằng tiếng Việt có dấu, trích dẫn chính xác mã chứng từ gốc."
    )
    proposal_vi: str = Field(
        description="Đề xuất hành động ở trạng thái chờ duyệt (Propose-Only) hoặc khẳng định chưa cần hành động với đơn IN_TRANSIT."
    )
    draft_text: str = Field(
        description="Bản nháp email/ticket khiếu nại, hoàn tiền hoặc điều chỉnh sổ ở trạng thái [DRAFT - CHỜ DUYỆT] kèm mã chứng từ gốc và token Zero-PII."
    )
    evidence_refs: list[str] = Field(
        description="Danh sách mã chứng từ gốc trích trực tiếp từ evidenceRecords."
    )


class ExplainResponse(BaseModel):
    """Output returned by POST /internal/explain (Deterministic numbers/approval locked)."""

    orderId: str
    merchantId: str
    viewMode: Literal["owner", "accountant"]
    rootCauseCode: str
    priorityTier: Literal["P1", "P2", "P3", "P4"]
    openExposureVnd: int
    expectedPayoutDate: str | None
    graceDeadline: str | None
    isInTransit: bool
    approvalRequiredLevels: Literal[0, 1, 2]
    changesBooks: bool
    proposalStatus: Literal["PROPOSED", "NO_ACTION"]
    causeVi: str
    proposalVi: str
    draftText: str
    evidenceRefs: list[str]
    modelUsed: str
    cached: bool
    fallbackUsed: bool
    latencyMs: float

