"""Pydantic request/response schemas for AI Service (aligned with Spring Boot MS3-01 DTOs)."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field, field_validator


class EvidenceRecordsInput(BaseModel):
    """Mirrors com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto (null-safe for Java JSON)."""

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

    @field_validator(
        "channelOrderRef",
        "providerCode",
        "methodCode",
        "contractId",
        "arOrderId",
        "maskedEvidenceSummary",
        mode="before",
    )
    @classmethod
    def _none_to_empty_str(cls, v: Any) -> str:
        return "" if v is None else str(v)

    @field_validator(
        "paymentIds",
        "settlementIds",
        "bankStatementIds",
        "shipmentIds",
        "refundIds",
        "glJournalIds",
        "ticketIds",
        mode="before",
    )
    @classmethod
    def _none_to_empty_list(cls, v: Any) -> list[str]:
        return [] if v is None else list(v)


class OpsTicketInput(BaseModel):
    """PII-masked ops ticket linked to an order."""

    ticketId: str = ""
    status: str = ""
    amountClaimedVnd: int | None = None
    symptom: str = ""
    latestNote: str = ""

    @field_validator("ticketId", "status", "symptom", "latestNote", mode="before")
    @classmethod
    def _none_to_empty_ticket_str(cls, v: Any) -> str:
        return "" if v is None else str(v)


class ExplainRequest(BaseModel):
    """Input sent from Spring Boot (:8080) to POST /internal/explain (null-safe for Java JSON)."""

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
    overdueDays: int | None = None
    feeBookedVnd: int | None = None
    contractualFeeVnd: int | None = None
    feeDiffVnd: int | None = None
    grossRefundVnd: int | None = None
    opsTickets: list[OpsTicketInput] = Field(default_factory=list)
    evidenceRecords: EvidenceRecordsInput

    @field_validator(
        "merchantName",
        "rootCauseLabelVi",
        "contractInfo",
        "ownerTeamAndSla",
        mode="before",
    )
    @classmethod
    def _none_to_empty_str(cls, v: Any) -> str:
        return "" if v is None else str(v)

    @field_validator("opsTickets", mode="before")
    @classmethod
    def _none_to_empty_tickets(cls, v: Any) -> list[Any]:
        return [] if v is None else list(v)


class LlmExplainOutput(BaseModel):
    """Strict Structured JSON returned by Gemini FAST for Branch 1."""

    cause_vi: str = Field(
        description="Giải thích ngắn gọn 1-2 câu nguyên nhân gốc bằng tiếng Việt có dấu, trích dẫn chính xác mã chứng từ gốc."
    )
    proposal_vi: str = Field(
        description="Đề xuất hành động ở trạng thái chờ duyệt (Propose-Only) hoặc khẳng định chưa cần hành động với đơn IN_TRANSIT / NONE."
    )
    draft_text: str = Field(
        description="Bản nháp email/ticket khiếu nại, hoàn tiền hoặc điều chỉnh sổ ở trạng thái [DRAFT - CHỜ DUYỆT] kèm mã chứng từ gốc."
    )
    evidence_refs: list[str] = Field(
        description="Danh sách mã chứng từ gốc trích trực tiếp từ evidenceRecords."
    )
    required_attachments: list[str] = Field(
        default_factory=list,
        description="Danh sách chứng từ/tài liệu đính kèm cần thiết khi gửi hồ sơ hoàn tiền, khiếu nại hoặc điều chỉnh sổ.",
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
    requiredAttachments: list[str] = Field(default_factory=list)
    modelUsed: str
    cached: bool
    fallbackUsed: bool
    latencyMs: float


# --- Branch 2 (PRO): Channel Advisory, VPBank Alternative §6.3 & 5 Guardrails ---


class ChannelBreakdownInput(BaseModel):
    """Per-channel KPI snapshot from Spring Boot GET /api/merchants/{id}/dashboard."""

    channelCode: str
    ordersCount: int = 0
    gmvVnd: int = 0
    exceptionCount: int = 0
    matchRate: float = 100.0
    effectiveFeeBps: int = 0
    deductionsVnd: int = 0
    openExposureVnd: int = 0
    inTransitCount: int = 0
    avgSettlementDays: float = 0.0


class SalesVsNonSalesInput(BaseModel):
    """Sales vs non-sales cashflow split from dashboard."""

    salesOrdersCount: int = 0
    salesGmvVnd: int = 0
    salesBankInflowVnd: int = 0
    nonSalesCount: int = 0
    nonSalesTotalAbsoluteVnd: int = 0
    nonSalesNetVnd: int = 0
    nonSalesInterestVnd: int = 0
    nonSalesBankFeeVnd: int = 0
    nonSalesCapitalInjectionVnd: int = 0
    nonSalesSharePercent: float = 0.0
    amlSignalCount: int = 0


class RmRiskSignalsInput(BaseModel):
    """RM risk & AML signals from dashboard."""

    refundCount: int = 0
    refundRatePercent: float = 0.0
    chargebackCount: int = 0
    chargebackRatePercent: float = 0.0
    disputeOrTicketCount: int = 0
    nonSalesRatioPercent: float = 0.0
    amlSignalCount: int = 0
    signals: list[str] = Field(default_factory=list)

    @field_validator("signals", mode="before")
    @classmethod
    def _none_to_empty_signals(cls, v: Any) -> list[str]:
        return [] if v is None else list(v)


class ChannelAdviceRequest(BaseModel):
    """Input sent to POST /internal/channel-advice (Zero-PII, pre-computed KPIs)."""

    merchantId: str
    activeMerchantId: str | None = None
    merchantName: str = ""
    businessTypeLabel: str = ""
    bankLabel: str = ""
    isHousehold: bool = False
    asOfDate: str = "02/12/2026"
    totalOrdersCount: int = 0
    totalRevenueVnd: int = 0
    matchRate: float = 100.0
    effectiveFeeBps: int = 0
    deductionsVnd: int = 0
    avgSettlementDays: float = 0.0
    openExposureVnd: int = 0
    redExposureVnd: int = 0
    yellowExposureVnd: int = 0
    greenAmountVnd: int = 0
    inTransitCount: int = 0
    channelBreakdown: list[ChannelBreakdownInput] = Field(default_factory=list)
    providerBreakdown: list[dict[str, Any]] = Field(default_factory=list)
    topRootCauses: list[dict[str, Any]] = Field(default_factory=list)
    inTransitOrderIds: list[str] = Field(default_factory=list)
    salesVsNonSales: SalesVsNonSalesInput = Field(default_factory=SalesVsNonSalesInput)
    rmRiskSignals: RmRiskSignalsInput = Field(default_factory=RmRiskSignalsInput)
    userPrompt: str = ""

    @field_validator("merchantName", "businessTypeLabel", "bankLabel", "asOfDate", "userPrompt", mode="before")
    @classmethod
    def _none_to_empty_str_adv(cls, v: Any) -> str:
        return "" if v is None else str(v)

    @field_validator("channelBreakdown", "providerBreakdown", "topRootCauses", "inTransitOrderIds", mode="before")
    @classmethod
    def _none_to_empty_channels(cls, v: Any) -> list[Any]:
        return [] if v is None else list(v)


class ChannelRecommendationItem(BaseModel):
    """Recommendation per existing or proposed channel (GIU / DOI / THEM / BO)."""

    channelCode: str
    action: Literal["GIU", "DOI", "THEM", "BO"]
    rationaleVi: str
    kpiSnapshot: str


class PaymentRailRiskItem(BaseModel):
    """Risk analysis across the 3 Payment Rails."""

    railCode: Literal["CARD_POS_ECOMP", "COD_MARKETPLACE", "QR_BANK_TRANSFER"]
    railNameVi: str
    riskLevel: Literal["LOW", "MEDIUM", "HIGH"]
    analysisVi: str


class VpbankAlternativeItem(BaseModel):
    """Honest VPBank Alternative (§6.3) comparison item using 01/08/2026 public fees + [Assumption]."""

    productId: Literal["MerchantQR", "SmartPOS", "SoftPOS", "EcomPay"]
    productName: str
    fitForMerchant: bool
    publicFee20260801: str
    assumptionNotes: str
    comparisonVi: str
    whatWouldMakeVpbankBetterVi: str = Field(
        default="",
        description="Điều kiện cụ thể để sản phẩm VPBank này vượt trội hơn phương án hiện tại (Case §6.3 vế 3).",
    )


class LlmChannelAdviceOutput(BaseModel):
    """Strict Structured JSON returned by Gemini PRO for Branch 2."""

    executive_summary_vi: str = Field(
        description="Tóm tắt điều hành 2-3 câu bằng tiếng Việt có dấu, nêu rõ khuyến nghị số 1 và tác động dòng tiền thực tế từ KPI."
    )
    channel_recommendations: list[ChannelRecommendationItem] = Field(
        description="Đánh giá từng kênh theo 4 nhóm hành động: GIU, DOI, THEM, BO dựa trên KPI đầu vào."
    )
    three_payment_rails_risk: list[PaymentRailRiskItem] = Field(
        description="Phân tích rủi ro đủ cả 3 Payment Rails: CARD_POS_ECOMP, COD_MARKETPLACE, QR_BANK_TRANSFER."
    )
    primary_recommendation_is_vpbank: bool = Field(
        description="True nếu khuyến nghị số 1 là sản phẩm VPBank, False nếu là kênh/giải pháp khác."
    )
    vpbank_alternatives: list[VpbankAlternativeItem] = Field(
        description="Khối so sánh trung thực VPBank Alternative (§6.3) theo biểu phí 01/08/2026, bắt buộc gắn [Assumption] cho SLA/ưu đãi chưa công bố."
    )
    data_gaps_and_assumptions: list[str] = Field(
        description="Danh sách các điểm thiếu dữ liệu hoặc giả định [Assumption], tuyệt đối không bịa số."
    )


class ChannelAdviceResponse(BaseModel):
    """Output returned by POST /internal/channel-advice."""

    merchantId: str
    asOfDate: str
    proposalStatus: Literal["PROPOSED", "BLOCKED", "NO_ACTION"]
    guardrailBlocked: bool = False
    guardrailCode: str | None = None
    guardrailMessageVi: str | None = None
    executiveSummaryVi: str
    channelRecommendations: list[ChannelRecommendationItem]
    threePaymentRailsRisk: list[PaymentRailRiskItem]
    primaryRecommendationIsVpbank: bool
    vpbankAlternatives: list[VpbankAlternativeItem]
    dataGapsAndAssumptions: list[str]
    modelUsed: str
    cached: bool
    fallbackUsed: bool
    latencyMs: float
