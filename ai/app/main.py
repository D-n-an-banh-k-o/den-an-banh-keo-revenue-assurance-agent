"""FastAPI AI Service (:8001) — Branch 1 Explain & Remediation (Zero-PII, Zero-Arithmetic)."""

from __future__ import annotations

from fastapi import FastAPI, HTTPException

from app.gemini_client import explain_order
from app.prompts import MODEL_TIERS
from app.schemas import ExplainRequest, ExplainResponse

app = FastAPI(
    title="AI Merchant Revenue Assurance Service",
    version="0.2.0",
    description="Tầng 2 Controlled Probabilistic AI (Zero-PII, Zero-Arithmetic, Propose-Only).",
)


@app.get("/health")
def health() -> dict[str, object]:
    return {
        "status": "ok",
        "service": "ai-revenue-assurance",
        "models": MODEL_TIERS,
        "zeroPii": True,
        "zeroArithmetic": True,
    }


@app.post("/internal/explain", response_model=ExplainResponse)
def internal_explain(req: ExplainRequest) -> ExplainResponse:
    """Branch 1 (FAST): Explain reconciliation order by viewMode + 1-click Propose-Only draft."""
    try:
        return explain_order(req, use_cache=True)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

