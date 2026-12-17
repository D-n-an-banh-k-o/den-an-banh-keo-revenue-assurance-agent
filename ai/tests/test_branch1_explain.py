"""Unit & FastAPI tests for MS3-04 Branch 1 (Explain & Remediation, Zero-Arithmetic, Zero-PII)."""

from __future__ import annotations

import sys
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

AI_DIR = Path(__file__).resolve().parent.parent
if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from app.gemini_client import clear_explain_cache, explain_order  # noqa: E402
from app.main import app  # noqa: E402
from app.pii_guard import assert_zero_pii  # noqa: E402
from app.schemas import EvidenceRecordsInput, ExplainRequest  # noqa: E402

client = TestClient(app)


def _make_ord_00373(view_mode: str = "accountant") -> ExplainRequest:
    return ExplainRequest(
        orderId="ORD-00373",
        merchantId="MCH-011",
        merchantName="Denim Dust Studio",
        viewMode=view_mode,  # type: ignore[arg-type]
        rootCauseCode="DUPLICATE_CAPTURE",
        rootCauseLabelVi="Thu trùng 2 lần",
        priorityTier="P1",
        openExposureVnd=-922807,
        gmvVnd=931000,
        customerPayableVnd=931000,
        contractualNetVnd=922807,
        actualSettledVnd=1845614,
        expectedPayoutDate="2026-10-16",
        graceDeadline="2026-10-19",
        isInTransit=False,
        isException=True,
        approvalRequiredLevels=2,
        changesBooks=True,
        contractInfo="CTR-0121 (VNPAY, phí 0,88%, T+1)",
        ownerTeamAndSla="payment_ops • Hạn P1: 24h",
        evidenceRecords=EvidenceRecordsInput(
            orderId="ORD-00373",
            merchantId="MCH-011",
            channelOrderRef="WEB00000297",
            providerCode="VNPAY",
            methodCode="QR_GATEWAY",
            contractId="CTR-0121",
            paymentIds=["PAY-000368", "PAY-000369"],
            settlementIds=["STL-00203"],
            bankStatementIds=["BNK-000512"],
            glJournalIds=["JNL-00373"],
        ),
    )


def _make_ord_02186(view_mode: str = "accountant") -> ExplainRequest:
    return ExplainRequest(
        orderId="ORD-02186",
        merchantId="MCH-018",
        merchantName="Organic Góc Bếp",
        viewMode=view_mode,  # type: ignore[arg-type]
        rootCauseCode="IN_TRANSIT",
        rootCauseLabelVi="Đang về trong hạn",
        priorityTier="P4",
        openExposureVnd=0,
        gmvVnd=120990,
        customerPayableVnd=120990,
        contractualNetVnd=120990,
        actualSettledVnd=0,
        expectedPayoutDate="2026-12-02",
        graceDeadline="2026-12-03",
        graceNote="Chưa cần hành động, chờ đến hết 03/12 (+1 ngày ân hạn)",
        isInTransit=True,
        isException=False,
        approvalRequiredLevels=0,
        changesBooks=False,
        evidenceRecords=EvidenceRecordsInput(
            orderId="ORD-02186",
            merchantId="MCH-018",
            providerCode="GHTK",
            contractId="CTR-0210",
            paymentIds=["PAY-002183"],
            shipmentIds=["SHP-000136"],
            glJournalIds=["JNL-02186"],
        ),
    )


def test_health_endpoint() -> None:
    res = client.get("/health")
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "ok"
    assert body["zeroPii"] is True
    assert body["zeroArithmetic"] is True


def test_fallback_when_api_errors_and_cache_hit() -> None:
    clear_explain_cache()
    req = _make_ord_00373("accountant")

    with patch("app.gemini_client.genai.Client", side_effect=TimeoutError("simulated timeout")):
        first = explain_order(req, use_cache=True)
        assert first.fallbackUsed is True
        assert first.cached is False
        assert first.openExposureVnd == -922807
        assert first.approvalRequiredLevels == 2
        assert first.proposalStatus == "PROPOSED"
        assert "PAY-000369" in first.evidenceRefs
        assert_zero_pii(first.model_dump())

        # Second call hits cache immediately
        second = explain_order(req, use_cache=True)
        assert second.cached is True
        assert second.orderId == "ORD-00373"


def test_in_transit_locks_no_action_and_no_complaint_draft() -> None:
    clear_explain_cache()
    req = _make_ord_02186("owner")
    with patch("app.gemini_client.genai.Client", side_effect=RuntimeError("offline")):
        res = explain_order(req, use_cache=False)

    assert res.isInTransit is True
    assert res.proposalStatus == "NO_ACTION"
    assert res.approvalRequiredLevels == 0
    assert res.openExposureVnd == 0
    assert "KHÓA — IN_TRANSIT" in res.draftText
    assert "2026-12-03" in res.proposalVi
    assert_zero_pii(res.model_dump())


def test_owner_mode_hides_accounting_codes() -> None:
    clear_explain_cache()
    req = _make_ord_00373("owner")
    with patch("app.gemini_client.genai.Client", side_effect=RuntimeError("offline")):
        res = explain_order(req, use_cache=False)

    combined = f"{res.causeVi} {res.proposalVi} {res.draftText}"
    assert "3387" not in combined
    assert "642" not in combined
    assert "131" not in combined
    assert_zero_pii(res.model_dump())


def test_internal_explain_endpoint_via_testclient() -> None:
    clear_explain_cache()
    req = _make_ord_00373("accountant")
    with patch("app.gemini_client.genai.Client", side_effect=RuntimeError("offline")):
        res = client.post("/internal/explain", json=req.model_dump())

    assert res.status_code == 200
    body = res.json()
    assert body["orderId"] == "ORD-00373"
    assert body["openExposureVnd"] == -922807
    assert body["approvalRequiredLevels"] == 2
    assert_zero_pii(body)

