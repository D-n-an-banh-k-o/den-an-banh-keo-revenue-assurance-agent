"""Run Branch 1 (FAST) on all 4 Demo Orders x 2 view modes (owner/accountant) and export log."""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path

AI_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = AI_DIR.parent
WORKSPACE_REPORT = (
    REPO_ROOT.parent / "DABK-Workspace" / "returns" / "ms3" / "ai-branch1-demo-logs.md"
)

if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from app.gemini_client import clear_explain_cache, explain_order  # noqa: E402
from app.pii_guard import assert_zero_pii, mask_pii  # noqa: E402
from app.schemas import EvidenceRecordsInput, ExplainRequest  # noqa: E402


def build_demo_requests() -> list[ExplainRequest]:
    """Exact 4 Demo Orders from MS3-01 (returns/ms3/kpi-api-sample-report.md)."""
    base_cases = [
        dict(
            orderId="ORD-00373",
            merchantId="MCH-011",
            merchantName="Denim Dust Studio",
            rootCauseCode="DUPLICATE_CAPTURE",
            rootCauseLabelVi="Thu trùng 2 lần (P1 Customer-Money-First)",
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
            contractInfo="CTR-0121 (VNPAY QR, phí 88 bps = 8.193đ, T+1)",
            ownerTeamAndSla="payment_ops • Hạn P1: trong 24 giờ",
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
                arOrderId="ORD-00373",
                glJournalIds=["JNL-00373"],
                maskedEvidenceSummary="ORD-00373 • PAY-000368, PAY-000369 • STL-00203 • BNK-000512 • JNL-00373",
            ),
        ),
        dict(
            orderId="ORD-00047",
            merchantId="MCH-018",
            merchantName="Organic Góc Bếp",
            rootCauseCode="COD_NOT_REMITTED",
            rootCauseLabelVi="COD quá hạn chưa đối soát (J&T, quá hạn 78 ngày kể từ hạn chót 15/09/2026 sau trừ lễ 02/09/2026)",
            priorityTier="P2",
            openExposureVnd=418460,
            gmvVnd=436000,
            customerPayableVnd=436000,
            contractualNetVnd=418460,
            actualSettledVnd=0,
            expectedPayoutDate="2026-09-14",
            graceDeadline="2026-09-15",
            isInTransit=False,
            isException=True,
            approvalRequiredLevels=1,
            changesBooks=False,
            contractInfo="CTR-0211 (J&T COD, SLA 7 ngày làm việc trừ lễ 02/09/2026 + 1 ngày ân hạn)",
            ownerTeamAndSla="cod_ops • Quá hạn 78 ngày tại mốc 02/12/2026",
            evidenceRecords=EvidenceRecordsInput(
                orderId="ORD-00047",
                merchantId="MCH-018",
                channelOrderRef="WEB00000047",
                providerCode="JNT",
                methodCode="COD",
                contractId="CTR-0211",
                paymentIds=["PAY-000045"],
                shipmentIds=["SHP-000003"],
                arOrderId="ORD-00047",
                glJournalIds=["JNL-00047"],
                maskedEvidenceSummary="ORD-00047 • CTR-0211 • PAY-000045 • SHP-000003 • JNL-00047",
            ),
        ),
        dict(
            orderId="ORD-02186",
            merchantId="MCH-018",
            merchantName="Organic Góc Bếp",
            rootCauseCode="IN_TRANSIT",
            rootCauseLabelVi="Đang trong hạn chờ GHTK quyết toán tiền thu hộ COD (đặt Thứ 7 sau 17h cutoff)",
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
            contractInfo="CTR-0210 (GHTK, cutoff 17h, T2–T6 + 1 ngày ân hạn)",
            ownerTeamAndSla="Không cần hành động — Chờ hết 03/12/2026",
            evidenceRecords=EvidenceRecordsInput(
                orderId="ORD-02186",
                merchantId="MCH-018",
                channelOrderRef="WEB00002186",
                providerCode="GHTK",
                methodCode="COD",
                contractId="CTR-0210",
                paymentIds=["PAY-002183"],
                shipmentIds=["SHP-000136"],
                arOrderId="ORD-02186",
                glJournalIds=["JNL-02186"],
                maskedEvidenceSummary="ORD-02186 • CTR-0210 • PAY-002183 • SHP-000136 • JNL-02186",
            ),
        ),
        dict(
            orderId="ORD-01386",
            merchantId="MCH-002",
            merchantName="Bún Bò Cô Ba",
            rootCauseCode="STALE_FEE_SCHEDULE",
            rootCauseLabelVi="Sổ cũ áp nhầm biểu phí MoMo (1,10% → 1,50% từ 15/10/2026)",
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
            contractInfo="CTR-0014 (MoMo đổi phí 110 bps → 150 bps từ 15/10/2026; chênh lệch phí trên sổ 552đ; TKT-000049 claim = 0đ)",
            ownerTeamAndSla="accounting • Không khiếu nại MoMo, chỉ điều chỉnh sổ 552đ (Nợ 642 / Có 131)",
            evidenceRecords=EvidenceRecordsInput(
                orderId="ORD-01386",
                merchantId="MCH-002",
                channelOrderRef="POS00001386",
                providerCode="MOMO",
                methodCode="EWALLET",
                contractId="CTR-0014",
                paymentIds=["PAY-001387"],
                settlementIds=["STL-01030"],
                bankStatementIds=["BNK-000078"],
                arOrderId="ORD-01386",
                glJournalIds=["JNL-01386"],
                ticketIds=["TKT-000049"],
                maskedEvidenceSummary="ORD-01386 • CTR-0014 • PAY-001387 • STL-01030 • BNK-000078 • JNL-01386 • TKT-000049",
            ),
        ),
    ]

    requests: list[ExplainRequest] = []
    for case in base_cases:
        for mode in ("accountant", "owner"):
            requests.append(ExplainRequest(**case, viewMode=mode))  # type: ignore[arg-type]
    return requests


def main() -> None:
    clear_explain_cache()
    requests = build_demo_requests()
    rows: list[tuple[ExplainRequest, dict, dict]] = []

    for idx, req in enumerate(requests):
        if idx > 0:
            time.sleep(3.5)
        masked_input = mask_pii(req.model_dump())
        assert_zero_pii(masked_input)
        resp = explain_order(req, use_cache=True)
        # In the offline demo report runner, wait & retry once if free-tier RPM triggered fallback
        if resp.fallbackUsed:
            time.sleep(8.0)
            resp = explain_order(req, use_cache=True)
        assert_zero_pii(resp.model_dump())
        print(
            f"[LIVE] {req.orderId} ({req.viewMode:10s}) -> {resp.modelUsed} "
            f"| fallback={resp.fallbackUsed} | {resp.latencyMs} ms | status={resp.proposalStatus}"
        )
        rows.append((req, masked_input, resp.model_dump()))

    # Verify cache hit on ORD-00373 accountant
    cache_check = explain_order(requests[0], use_cache=True)
    print(f"[CACHE] {cache_check.orderId} ({cache_check.viewMode}) -> cached={cache_check.cached}, {cache_check.latencyMs} ms")

    # Render markdown report
    lines: list[str] = [
        "# MS3-04 — Nhật ký Thực thi AI Nhánh 1: Explain & Remediation (4 Đơn Demo × 2 Chế độ)",
        "",
        "- Người thực hiện: Nguyễn Việt Hoàn (DEV 2 — `nguyen_viet_hoan`)",
        "- Ticket & Milestone: `MS3-04` (Issue `#29`, hạn nộp `12:00 – 18/12/2026`)",
        "- Endpoint: `POST /internal/explain` (`ai/app/main.py`, `ai/app/gemini_client.py`, `ai/app/prompts.py`)",
        "- Model tầng `FAST`: `gemini-3.5-flash-lite` (`store=False`, Pydantic Structured JSON, cache theo `(orderId, viewMode)`, timeout + deterministic fallback)",
        "- Kiểm chứng Zero-PII & Zero-Arithmetic: 100% đầu vào và đầu ra đi qua `mask_pii()` + `assert_zero_pii()`; toàn bộ số tiền, ngày payout và `approvalRequiredLevels` khóa cứng từ Engine Tầng 1 (`MS3-01`).",
        "",
        "---",
        "",
        "## 1. Bảng tổng hợp 8 lượt chạy thực tế (4 Đơn Demo × 2 chế độ `accountant` / `owner`)",
        "",
        "| Đơn hàng | Merchant | Chế độ | Mã lỗi | `openExposureVnd` | Cấp duyệt | Trạng thái | Model | Fallback | Độ trễ (ms) |",
        "| --- | --- | --- | --- | ---: | :---: | --- | --- | :---: | ---: |",
    ]

    for req, _masked_in, out in rows:
        lines.append(
            f"| `{req.orderId}` | `{req.merchantId}` | `{req.viewMode}` | `{out['rootCauseCode']}` "
            f"| `{out['openExposureVnd']}` | `{out['approvalRequiredLevels']}` | `{out['proposalStatus']}` "
            f"| `{out['modelUsed']}` | `{out['fallbackUsed']}` | `{out['latencyMs']}` |"
        )

    lines.extend(
        [
            "",
            f"- Kiểm chứng cache `(orderId, viewMode)` trên `ORD-00373 (accountant)`: `cached = {cache_check.cached}`, độ trễ `{cache_check.latencyMs} ms`.",
            "",
            "---",
            "",
            "## 2. Toàn văn Log Input (đã mask PII) & Output theo từng đơn",
            "",
        ]
    )

    for idx, (req, masked_in, out) in enumerate(rows, start=1):
        lines.extend(
            [
                f"### 2.{idx}. `{req.orderId}` (`{req.merchantId}`) — Chế độ `{req.viewMode}`",
                "",
                "**Input đã mask PII (`evidenceRecords` từ MS3-01):**",
                "```json",
                json.dumps(masked_in, ensure_ascii=False, indent=2),
                "```",
                "",
                "**Output từ `POST /internal/explain`:**",
                "```json",
                json.dumps(out, ensure_ascii=False, indent=2),
                "```",
                "",
            ]
        )

    WORKSPACE_REPORT.parent.mkdir(parents=True, exist_ok=True)
    WORKSPACE_REPORT.write_text("\n".join(lines), encoding="utf-8")
    print(f"Wrote report to {WORKSPACE_REPORT}")


if __name__ == "__main__":
    main()

