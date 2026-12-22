"""Unit & FastAPI tests for MS3-04 Branch 1 (Explain & Remediation, Zero-Arithmetic, Zero-PII)."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

from fastapi.testclient import TestClient

AI_DIR = Path(__file__).resolve().parent.parent
if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from app.gemini_client import clear_explain_cache, explain_order  # noqa: E402
from app.main import app  # noqa: E402
from app.pii_guard import assert_zero_pii, find_pii_leaks, mask_pii  # noqa: E402
from app.schemas import EvidenceRecordsInput, ExplainRequest  # noqa: E402

client = TestClient(app)


def _make_ord_00373(view_mode: str = "accountant", merchant_id: str = "MCH-011") -> ExplainRequest:
    return ExplainRequest(
        orderId="ORD-00373",
        merchantId=merchant_id,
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
            merchantId=merchant_id,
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
        rootCauseLabelVi="Đang trong hạn chờ GHTK quyết toán tiền thu hộ COD",
        priorityTier="P4",
        openExposureVnd=0,
        gmvVnd=120990,
        customerPayableVnd=120990,
        contractualNetVnd=120990,
        actualSettledVnd=0,
        expectedPayoutDate="2026-12-02",
        graceDeadline="2026-12-03",
        graceNote="Chưa cần hành động, chờ đến hết 03/12/2026 (+1 ngày ân hạn)",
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


def _make_ord_01386(view_mode: str = "accountant") -> ExplainRequest:
    return ExplainRequest(
        orderId="ORD-01386",
        merchantId="MCH-002",
        merchantName="Bún Bò Cô Ba",
        viewMode=view_mode,  # type: ignore[arg-type]
        rootCauseCode="STALE_FEE_SCHEDULE",
        rootCauseLabelVi="Sổ cũ áp nhầm biểu phí MoMo",
        priorityTier="P3",
        openExposureVnd=0,
        gmvVnd=138000,
        customerPayableVnd=138000,
        contractualNetVnd=135930,
        actualSettledVnd=135930,
        expectedPayoutDate="2026-10-20",
        graceDeadline="2026-10-21",
        isInTransit=False,
        isException=True,
        approvalRequiredLevels=2,
        changesBooks=True,
        contractInfo="CTR-0014 (MoMo đổi phí 110 bps -> 150 bps từ 15/10/2026; chênh lệch 552đ)",
        ownerTeamAndSla="accounting • Không khiếu nại MoMo, chỉnh sổ 552đ",
        evidenceRecords=EvidenceRecordsInput(
            orderId="ORD-01386",
            merchantId="MCH-002",
            providerCode="MOMO",
            contractId="CTR-0014",
            paymentIds=["PAY-001387"],
            settlementIds=["STL-01030"],
            bankStatementIds=["BNK-000078"],
            glJournalIds=["JNL-01386"],
            ticketIds=["TKT-000049"],
        ),
    )


def test_health_endpoint() -> None:
    res = client.get("/health")
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "ok"
    assert body["zeroPii"] is True
    assert body["zeroArithmetic"] is True


def test_live_llm_success_grounding_store_false_and_cache_isolation() -> None:
    clear_explain_cache()
    req_m11 = _make_ord_00373("accountant", merchant_id="MCH-011")
    req_m18 = _make_ord_00373("accountant", merchant_id="MCH-018")

    fake_json = json.dumps(
        {
            "cause_vi": "Đơn ORD-00373 bị thu trùng PAY-000369 với openExposureVnd -922.807đ.",
            "proposal_vi": "Đề xuất duyệt 2 cấp ghi tạm giữ TK 3387 và hoàn tiền khách.",
            "draft_text": "[DRAFT - CHỜ DUYỆT] Hoàn giao dịch trùng PAY-000369 cho [BUYER_NAME_MASKED].",
            "evidence_refs": ["PAY-000369", "FAKE-HALLUCINATED-999", "STL-00203"],
        },
        ensure_ascii=False,
    )
    mock_client = MagicMock()
    mock_client.interactions.create.return_value = SimpleNamespace(output_text=fake_json)

    with patch("app.gemini_client.genai.Client", return_value=mock_client), patch.dict(
        "os.environ", {"GEMINI_API_KEY": "fake-key-for-unit-test"}
    ):
        res1 = explain_order(req_m11, use_cache=True)
        assert res1.fallbackUsed is False
        assert res1.cached is False
        # Grounding: drops FAKE-HALLUCINATED-999 and guarantees orderId is first
        assert res1.evidenceRefs[0] == "ORD-00373"
        assert "FAKE-HALLUCINATED-999" not in res1.evidenceRefs
        assert "PAY-000369" in res1.evidenceRefs
        # Verify store=False and attempts=1
        call_kwargs = mock_client.interactions.create.call_args.kwargs
        assert call_kwargs["store"] is False
        assert call_kwargs["timeout"] == 15.0

        # Same merchantId hits cache
        res1_cached = explain_order(req_m11, use_cache=True)
        assert res1_cached.cached is True
        assert mock_client.interactions.create.call_count == 1

        # Different merchantId with same orderId MUST NOT hit MCH-011 cache (Tenant Isolation)
        res_m18 = explain_order(req_m18, use_cache=True)
        assert res_m18.cached is False
        assert res_m18.merchantId == "MCH-018"
        assert mock_client.interactions.create.call_count == 2


def test_fallback_is_never_cached() -> None:
    clear_explain_cache()
    req = _make_ord_00373("accountant")

    with patch("app.gemini_client.genai.Client", side_effect=TimeoutError("simulated timeout")), patch.dict(
        "os.environ", {"GEMINI_API_KEY": "fake-key-for-unit-test"}
    ):
        first = explain_order(req, use_cache=True)
        assert first.fallbackUsed is True
        assert first.cached is False

        # Second call MUST NOT serve cached fallback
        second = explain_order(req, use_cache=True)
        assert second.fallbackUsed is True
        assert second.cached is False


def test_owner_mode_leaking_accounting_code_triggers_fallback() -> None:
    clear_explain_cache()
    req = _make_ord_01386("owner")
    bad_owner_json = json.dumps(
        {
            "cause_vi": "Đơn ORD-01386 lệch 552đ cần hạch toán tài khoản 642 và TK 3387.",
            "proposal_vi": "Đề xuất chỉnh sổ Nợ/Có.",
            "draft_text": "[DRAFT] Chỉnh sổ ORD-01386.",
            "evidence_refs": ["ORD-01386", "PAY-001387"],
        },
        ensure_ascii=False,
    )
    mock_client = MagicMock()
    mock_client.interactions.create.return_value = SimpleNamespace(output_text=bad_owner_json)

    with patch("app.gemini_client.genai.Client", return_value=mock_client), patch.dict(
        "os.environ", {"GEMINI_API_KEY": "fake-key-for-unit-test"}
    ):
        res = explain_order(req, use_cache=False)

    assert res.fallbackUsed is True
    combined = f"{res.causeVi} {res.proposalVi} {res.draftText}"
    assert "642" not in combined
    assert "3387" not in combined
    assert "131" not in combined
    assert_zero_pii(res.model_dump())


def test_in_transit_dispute_suggestion_triggers_fallback() -> None:
    clear_explain_cache()
    req = _make_ord_02186("owner")
    bad_in_transit_json = json.dumps(
        {
            "cause_vi": "Đơn ORD-02186 chưa thấy tiền.",
            "proposal_vi": "Hãy gửi khiếu nại ngay cho GHTK để đòi tiền.",
            "draft_text": "Khiếu nại GHTK",
            "evidence_refs": ["ORD-02186"],
        },
        ensure_ascii=False,
    )
    mock_client = MagicMock()
    mock_client.interactions.create.return_value = SimpleNamespace(output_text=bad_in_transit_json)

    with patch("app.gemini_client.genai.Client", return_value=mock_client), patch.dict(
        "os.environ", {"GEMINI_API_KEY": "fake-key-for-unit-test"}
    ):
        res = explain_order(req, use_cache=False)

    assert res.fallbackUsed is True
    assert res.isInTransit is True
    assert res.proposalStatus == "NO_ACTION"
    assert "KHÓA — IN_TRANSIT" in res.draftText
    assert "03/12/2026" in res.proposalVi
    assert_zero_pii(res.model_dump())


def test_java_null_fields_accepted_without_422() -> None:
    clear_explain_cache()
    java_null_payload = {
        "orderId": "ORD-01386",
        "merchantId": "MCH-002",
        "merchantName": None,
        "viewMode": "accountant",
        "rootCauseCode": "STALE_FEE_SCHEDULE",
        "rootCauseLabelVi": None,
        "priorityTier": "P3",
        "openExposureVnd": 0,
        "isInTransit": False,
        "isException": True,
        "approvalRequiredLevels": 2,
        "changesBooks": True,
        "contractInfo": None,
        "ownerTeamAndSla": None,
        "evidenceRecords": {
            "orderId": "ORD-01386",
            "merchantId": "MCH-002",
            "channelOrderRef": None,
            "providerCode": None,
            "methodCode": None,
            "contractId": None,
            "paymentIds": None,
            "settlementIds": None,
            "bankStatementIds": None,
            "shipmentIds": None,
            "refundIds": None,
            "arOrderId": None,
            "glJournalIds": None,
            "ticketIds": None,
            "maskedEvidenceSummary": None,
        },
    }
    with patch("app.gemini_client.genai.Client", side_effect=RuntimeError("offline")):
        res = client.post("/internal/explain", json=java_null_payload)

    assert res.status_code == 200
    body = res.json()
    assert body["orderId"] == "ORD-01386"
    assert body["approvalRequiredLevels"] == 2
    assert_zero_pii(body)


def test_pii_guard_catches_camelcase_keys_and_address_line() -> None:
    camel_payload = {
        "customerName": "Nguyen Van A",
        "buyerNameMasked": "Tran Thi B",
        "shipAddressMasked": "Số 21, Hoàn Kiếm, Hà Nội",
        "payerAccountNo": "880000009973",
        "note": "Giao tại Số 34, Quận 3, TP. Hồ Chí Minh",
    }
    leaks = find_pii_leaks(camel_payload)
    assert len(leaks) >= 5
    masked = mask_pii(camel_payload)
    assert masked["customerName"] == "[BUYER_NAME_MASKED]"
    assert masked["buyerNameMasked"] == "[BUYER_NAME_MASKED]"
    assert masked["shipAddressMasked"] == "[ADDRESS_MASKED]"
    assert masked["payerAccountNo"] == "[ACCOUNT_MASKED]"
    assert "[ADDRESS_MASKED]" in masked["note"]
    assert_zero_pii(masked)


def test_branch1_vnd_grounding_tenant_403_and_none_no_action(monkeypatch: pytest.MonkeyPatch) -> None:
    # 1) X-Active-Merchant-Id mismatch on /internal/explain -> HTTP 403
    base_payload = {
        "orderId": "ORD-00999",
        "merchantId": "MCH-018",
        "viewMode": "accountant",
        "rootCauseCode": "NONE",
        "priorityTier": "P4",
        "openExposureVnd": 0,
        "isInTransit": False,
        "isException": False,
        "approvalRequiredLevels": 0,
        "changesBooks": False,
        "evidenceRecords": {"orderId": "ORD-00999", "merchantId": "MCH-018"},
    }
    resp_403 = client.post(
        "/internal/explain",
        json=base_payload,
        headers={"X-Active-Merchant-Id": "MCH-011"},
    )
    assert resp_403.status_code == 403

    # 2) rootCauseCode == "NONE" -> proposalStatus == "NO_ACTION"
    monkeypatch.setenv("GEMINI_API_KEY", "your_gemini_api_key_here")
    resp_none = client.post("/internal/explain", json=base_payload)
    assert resp_none.status_code == 200
    assert resp_none.json()["proposalStatus"] == "NO_ACTION"

    # 3) Ungrounded VND number in LLM output triggers deterministic fallback
    monkeypatch.setenv("GEMINI_API_KEY", "test-key-vnd-grounding")
    bad_vnd_json = json.dumps(
        {
            "cause_vi": "Đơn bị lệch 999.999đ không có trong JSON.",
            "proposal_vi": "Đề xuất chờ duyệt.",
            "draft_text": "[DRAFT - CHỜ DUYỆT]",
            "evidence_refs": ["ORD-00999"],
            "required_attachments": [],
        },
        ensure_ascii=False,
    )

    class _FakeInteractions:
        def create(self, **kwargs):  # type: ignore[no-untyped-def]
            return SimpleNamespace(output_text=bad_vnd_json)

    class _FakeClient:
        def __init__(self, **kwargs):  # type: ignore[no-untyped-def]
            self.interactions = _FakeInteractions()

    from app import gemini_client

    monkeypatch.setattr(gemini_client.genai, "Client", _FakeClient)
    err_payload = {**base_payload, "rootCauseCode": "COD_NOT_REMITTED", "isException": True, "openExposureVnd": 418460, "approvalRequiredLevels": 1}
    resp_fb = client.post("/internal/explain", json=err_payload)
    assert resp_fb.status_code == 200
    assert resp_fb.json()["fallbackUsed"] is True


def test_branch1_grounded_context_numbers_vnd_variants_and_numeric_order_ref(monkeypatch) -> None:
    clear_explain_cache()
    monkeypatch.setenv("GEMINI_API_KEY", "test-key-grounding-hardening")
    payload = {
        "orderId": "ORD-00799",
        "merchantId": "MCH-011",
        "viewMode": "accountant",
        "rootCauseCode": "COMMISSION_NOT_ACCRUED",
        "priorityTier": "P3",
        "openExposureVnd": 0,
        "isInTransit": False,
        "isException": True,
        "approvalRequiredLevels": 2,
        "changesBooks": True,
        "contractInfo": "CTR-0122 (phí cố định 1.500đ)",
        "evidenceRecords": {
            "orderId": "ORD-00799",
            "merchantId": "MCH-011",
            "channelOrderRef": "2611128490312456",
            "maskedEvidenceSummary": "Payout đã trừ hoa hồng 137.200đ nhưng sổ chưa ghi TK 6422.",
        },
    }
    good_json = json.dumps(
        {
            "cause_vi": "Đơn ORD-00799 (mã sàn 2611128490312456) đã bị trừ hoa hồng 137.200 đồng và phí 1.500 VNĐ.",
            "proposal_vi": "Đề xuất ghi bổ sung chi phí hoa hồng 137.200đ.",
            "draft_text": "[DRAFT] Ghi nhận hoa hồng 137.200đ cho đơn ORD-00799.",
            "evidence_refs": ["ORD-00799"],
            "required_attachments": ["Bảng kê sàn"],
        },
        ensure_ascii=False,
    )
    mock_client = MagicMock()
    mock_client.interactions.create.return_value = SimpleNamespace(output_text=good_json)
    from app import gemini_client

    monkeypatch.setattr(gemini_client.genai, "Client", lambda **kw: mock_client)
    resp_ok = client.post("/internal/explain", json=payload, headers={"X-Active-Merchant-Id": "MCH-011"})
    assert resp_ok.status_code == 200
    assert resp_ok.json()["fallbackUsed"] is False

    # Ungrounded number written with 'đồng' MUST still trigger fallback
    clear_explain_cache()
    bad_dong_json = good_json.replace("137.200 đồng", "888.888 đồng")
    mock_client.interactions.create.return_value = SimpleNamespace(output_text=bad_dong_json)
    resp_bad = client.post("/internal/explain", json=payload, headers={"X-Active-Merchant-Id": "MCH-011"})
    assert resp_bad.status_code == 200
    assert resp_bad.json()["fallbackUsed"] is True
