"""FastAPI AI Service (:8001) — Branch 1 Explain & Branch 2 Channel Advisory (Zero-PII, Zero-Arithmetic)."""

from __future__ import annotations

from fastapi import FastAPI, Header, HTTPException

from app.advisory_service import advise_channels
from app.gemini_client import explain_order
from app.pii_guard import mask_pii
from app.prompts import MODEL_TIERS
from app.schemas import (
    ChannelAdviceRequest,
    ChannelAdviceResponse,
    ExplainRequest,
    ExplainResponse,
)

app = FastAPI(
    title="AI Merchant Revenue Assurance Service",
    version="1.0.0",
    description="Tầng 2 Controlled Probabilistic AI (Zero-PII, Zero-Arithmetic, Propose-Only).",
)


@app.get("/health")
def health() -> dict[str, object]:
    return {
        "status": "ok",
        "service": "ai-revenue-assurance",
        "version": "1.0.0",
        "models": MODEL_TIERS,
        "zeroPii": True,
        "zeroArithmetic": True,
    }


@app.post("/internal/explain", response_model=ExplainResponse)
def internal_explain(
    req: ExplainRequest,
    x_active_merchant_id: str | None = Header(default=None, alias="X-Active-Merchant-Id"),
) -> ExplainResponse:
    """Branch 1 (FAST): Explain reconciliation order by viewMode + 1-click Propose-Only draft."""
    if x_active_merchant_id and x_active_merchant_id.strip().upper() != req.merchantId.strip().upper():
        raise HTTPException(
            status_code=403,
            detail=(
                f"403 Forbidden (Tenant Isolation): Header X-Active-Merchant-Id ({x_active_merchant_id}) "
                f"không khớp với merchantId ({req.merchantId})."
            ),
        )
    try:
        return explain_order(req, use_cache=True)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(mask_pii(str(exc)))[:120]) from exc


@app.post("/internal/channel-advice", response_model=ChannelAdviceResponse)
def internal_channel_advice(
    req: ChannelAdviceRequest,
    x_active_merchant_id: str | None = Header(default=None, alias="X-Active-Merchant-Id"),
) -> ChannelAdviceResponse:
    """Branch 2 (PRO): Channel Advisory + VPBank Alternative §6.3 + 5 Guardrails."""
    effective_req = req
    if x_active_merchant_id:
        # Trusted header ALWAYS overrides body activeMerchantId to prevent tenant bypass
        effective_req = req.model_copy(update={"activeMerchantId": x_active_merchant_id})
    try:
        result = advise_channels(effective_req, use_cache=True)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(mask_pii(str(exc)))[:120]) from exc

    if result.guardrailBlocked and result.guardrailCode == "TENANT_ISOLATION":
        raise HTTPException(status_code=403, detail=result.guardrailMessageVi or "403 Forbidden: Tenant Isolation")
    return result
