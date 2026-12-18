"""Branch 2 (PRO): Channel Advisory, VPBank Alternative §6.3, LRU Cache & Deterministic Fallback."""

from __future__ import annotations

import hashlib
import json
import os
import time
from collections import OrderedDict
from pathlib import Path

from dotenv import load_dotenv
from google import genai

from app.guardrails import (
    GuardrailDecision,
    evaluate_preflight_guardrails,
    validate_llm_advisory_output,
)
from app.pii_guard import assert_zero_pii, mask_pii
from app.prompts import (
    BRANCH2_ADVISORY_SYSTEM_INSTRUCTION,
    MODEL_TIERS,
    PRO_TIMEOUT_MS,
    PRO_TIMEOUT_SECONDS,
    build_branch2_advisory_prompt,
)
from app.schemas import (
    ChannelAdviceRequest,
    ChannelAdviceResponse,
    ChannelRecommendationItem,
    LlmChannelAdviceOutput,
    PaymentRailRiskItem,
    VpbankAlternativeItem,
)

AI_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = AI_DIR.parent

MAX_ADVISORY_CACHE_SIZE: int = 128
_ADVISORY_CACHE: OrderedDict[tuple[str, str, str, int, int], ChannelAdviceResponse] = OrderedDict()


def clear_advisory_cache() -> None:
    """Clear in-memory Branch 2 cache (useful for testing)."""
    _ADVISORY_CACHE.clear()


def _cache_put(key: tuple[str, str, str, int, int], value: ChannelAdviceResponse) -> None:
    if value.fallbackUsed or value.guardrailBlocked:
        return
    _ADVISORY_CACHE[key] = value
    _ADVISORY_CACHE.move_to_end(key)
    while len(_ADVISORY_CACHE) > MAX_ADVISORY_CACHE_SIZE:
        _ADVISORY_CACHE.popitem(last=False)


def _format_vnd(amount: int) -> str:
    sign = "-" if amount < 0 else ""
    return f"{sign}{abs(amount):,}".replace(",", ".") + "đ"


def _build_blocked_response(
    req: ChannelAdviceRequest,
    decision: GuardrailDecision,
    latency_ms: float = 0.2,
) -> ChannelAdviceResponse:
    """Return a safe Zero-PII blocked response when a hard guardrail triggers."""
    response = ChannelAdviceResponse(
        merchantId=req.merchantId,
        asOfDate=req.asOfDate,
        proposalStatus="BLOCKED",
        guardrailBlocked=True,
        guardrailCode=decision.guardrail_code,
        guardrailMessageVi=decision.message_vi,
        executiveSummaryVi=decision.message_vi or "Yêu cầu bị chặn bởi Guardrail bảo mật.",
        channelRecommendations=[],
        threePaymentRailsRisk=[],
        primaryRecommendationIsVpbank=False,
        vpbankAlternatives=[],
        dataGapsAndAssumptions=[
            "Yêu cầu không vượt qua kiểm tra Guardrail trước khi gọi mô hình AI."
        ],
        modelUsed="guardrail-preflight",
        cached=False,
        fallbackUsed=False,
        latencyMs=latency_ms,
    )
    assert_zero_pii(response.model_dump())
    return response


def _build_deterministic_vpbank_alternatives(req: ChannelAdviceRequest) -> list[VpbankAlternativeItem]:
    """Build honest VPBank Alternative (§6.3) comparison using 01/08/2026 public fees + [Assumption]."""
    is_household = req.isHousehold
    has_web = any(c.channelCode.upper() == "WEB" for c in req.channelBreakdown)
    has_pos = any(c.channelCode.upper() == "POS" for c in req.channelBreakdown)
    pos_gmv = sum(c.gmvVnd for c in req.channelBreakdown if c.channelCode.upper() == "POS")

    return [
        VpbankAlternativeItem(
            productId="MerchantQR",
            productName="VPBank MerchantQR / QR Payment",
            fitForMerchant=True,
            publicFee20260801=(
                "VietQR Pay 0,3%; VietQR Global 0,6%; QR quốc tế thẻ VN 0,6%–2,2%, ngoài VN 1,5%–3,8% "
                "(chưa VAT, hiệu lực 01/08/2026 — [Vietnam Market Evidence — S14])."
            ),
            assumptionNotes=(
                "[Assumption] Chương trình 'Zero Fee' SME 2026 (01/01–31/12/2026) chưa nêu rõ khoản miễn; "
                "ưu đãi 0%/0,3% hết hạn 26/11/2026 nên giữ kịch bản thận trọng 0%–0,3%. "
                "[Assumption] Định dạng file/API đối soát và mã tham chiếu theo đơn chưa công bố."
            ),
            comparisonVi=(
                "Phù hợp thay thế chuyển khoản thường để tạo VietQR động theo đơn, tự khớp giao dịch, "
                "gom dòng tiền bán hàng về VPBank NEOBiz và tách bạch dòng tiền cá nhân/non-sales."
            ),
        ),
        VpbankAlternativeItem(
            productId="EcomPay",
            productName="VPBank EcomPay (Cổng thanh toán trực tuyến)",
            fitForMerchant=has_web or not is_household,
            publicFee20260801=(
                "Thẻ ghi nợ nội địa 0,7%; quốc tế trong VN 1,4%–2,2%; ngoài VN 3,5%–3,8%; "
                "phí GD nội địa 1.500đ/GD, quốc tế 2.500–3.000đ/GD + 700.000đ/MID/tháng "
                "(hiệu lực 01/08/2026 — [Vietnam Market Evidence — S14])."
            ),
            assumptionNotes=(
                "[Assumption] Chu kỳ quyết toán T+N và định dạng file đối soát EcomPay chưa công bố công khai; "
                "phí ví/cổng sandbox (MoMo, VNPay, OnePay) ghi nhận [Không công bố — theo hợp đồng], không gán cho VPBank."
            ),
            comparisonVi=(
                "Nếu kênh WEB đang gặp tỷ lệ lỗi đối soát/thu trùng cao, có thể cân nhắc chuẩn hóa về EcomPay "
                "để VPBank trực tiếp làm acquirer xử lý tranh chấp thẻ và gom payout về một đầu mối."
            ),
        ),
        VpbankAlternativeItem(
            productId="SmartPOS",
            productName="VPBank POS / SmartPOS",
            fitForMerchant=(not is_household) and (has_pos or pos_gmv >= 5_000_000),
            publicFee20260801=(
                "Thẻ ghi nợ nội địa 0,7%; quốc tế trong VN 1,2%–2,2%, ngoài VN 3,5%–3,8%; "
                "thuê POS 3G 160.000đ/tháng, SmartPOS 200.000đ/tháng (miễn nếu doanh số POS ≥ 60.000.000đ/tháng — S14)."
            ),
            assumptionNotes=(
                "[Assumption] Chu kỳ T+N chưa công bố công khai; điều kiện miễn thuê máy ≥ 60tr/tháng cần đối chiếu doanh số thực."
            ),
            comparisonVi=(
                "Phù hợp SME có quầy thu ngân giá trị thẻ cao; hiện doanh số POS sandbox chưa đạt ngưỡng 60tr/tháng "
                "nên cần tính phí thuê 200.000đ/tháng vào bài toán chi phí."
            ),
        ),
        VpbankAlternativeItem(
            productId="SoftPOS",
            productName="VPBank SoftPOS (Tap to Phone / NEO Accept)",
            fitForMerchant=is_household or not has_pos,
            publicFee20260801=(
                "MDR thẻ như POS (0,7% nội địa; 1,2%–3,8% quốc tế); phí duy trì 50.000đ/tháng/SoftPOS "
                "(miễn nếu doanh số ≥ 100.000.000đ/tháng — S14)."
            ),
            assumptionNotes=(
                "[Assumption] T+N và điều kiện chi tiết gói quảng bá NEO Accept 'Miễn phí quẹt POS' chưa nêu đủ trong biểu phí -> cần xác minh VPBank."
            ),
            comparisonVi=(
                "Lựa chọn chi phí cố định thấp nhất (50.000đ/tháng) cho Hộ kinh doanh hoặc điểm bán chưa muốn đầu tư máy POS cứng."
            ),
        ),
    ]


def build_deterministic_advisory_fallback(
    req: ChannelAdviceRequest,
    missing_data_flag: bool = False,
    latency_ms: float = 0.0,
) -> ChannelAdviceResponse:
    """Deterministic Zero-Arithmetic & Zero-PII fallback for Branch 2 PRO tier."""
    safe_req = ChannelAdviceRequest.model_validate(mask_pii(req.model_dump()))

    channel_recs: list[ChannelRecommendationItem] = []
    for ch in safe_req.channelBreakdown:
        if ch.matchRate >= 95.0 and ch.openExposureVnd == 0:
            action = "GIU"
            rationale = (
                f"Kênh {ch.channelCode} đạt matchRate {ch.matchRate:.2f}%, openExposureVnd = 0đ, "
                f"quyết toán trung bình {ch.avgSettlementDays:.2f} ngày — tiếp tục duy trì và chuẩn hóa chứng từ."
            )
        elif ch.matchRate < 85.0 or ch.openExposureVnd != 0:
            action = "DOI"
            rationale = (
                f"Kênh {ch.channelCode} có matchRate {ch.matchRate:.2f}%, {ch.exceptionCount} đơn ngoại lệ, "
                f"openExposureVnd = {_format_vnd(ch.openExposureVnd)}, phí hiệu dụng {ch.effectiveFeeBps} bps — "
                f"đề xuất tối ưu luồng đối soát hoặc chuyển dần sang cổng/QR động có mã tham chiếu chuẩn."
            )
        else:
            action = "GIU"
            rationale = (
                f"Kênh {ch.channelCode} đạt matchRate {ch.matchRate:.2f}% với phí hiệu dụng {ch.effectiveFeeBps} bps "
                f"(khấu trừ {_format_vnd(ch.deductionsVnd)}) — giữ vận hành kèm theo dõi ngoại lệ."
            )
        channel_recs.append(
            ChannelRecommendationItem(
                channelCode=ch.channelCode,
                action=action,
                rationaleVi=rationale,
                kpiSnapshot=(
                    f"{ch.ordersCount} đơn • GMV {_format_vnd(ch.gmvVnd)} • "
                    f"matchRate {ch.matchRate:.2f}% • {ch.effectiveFeeBps} bps"
                ),
            )
        )

    # Recommend adding MerchantQR if not yet using dynamic QR
    channel_recs.append(
        ChannelRecommendationItem(
            channelCode="VPBANK_MERCHANT_QR",
            action="THEM",
            rationaleVi=(
                "Đề xuất bổ sung VPBank MerchantQR (VietQR động theo đơn) để tự động khớp tiền về, "
                "tách bạch dòng tiền bán hàng và non-sales trên tài khoản NEOBiz."
            ),
            kpiSnapshot="Biểu phí công khai 01/08/2026: 0,3% (Zero Fee 2026 có điều kiện [Assumption])",
        )
    )

    non_sales_pct = safe_req.salesVsNonSales.nonSalesSharePercent
    aml_count = safe_req.salesVsNonSales.amlSignalCount or safe_req.rmRiskSignals.amlSignalCount
    cap_inj = safe_req.salesVsNonSales.nonSalesCapitalInjectionVnd
    cb_count = safe_req.rmRiskSignals.chargebackCount

    rails = [
        PaymentRailRiskItem(
            railCode="CARD_POS_ECOMP",
            railNameVi="Thẻ / POS / EcomPay (Chargeback & Representment)",
            riskLevel="HIGH" if (safe_req.redExposureVnd < 0 or cb_count > 0) else "MEDIUM",
            analysisVi=(
                f"Ghi nhận {cb_count} ca chargeback và redExposureVnd = {_format_vnd(safe_req.redExposureVnd)} "
                "(ưu tiên P1 hoàn tiền khách hàng nếu có thu trùng DUPLICATE_CAPTURE). "
                "Cần lưu đủ chứng từ giao hàng/hóa đơn để giảm rủi ro trích nợ ngược (representment) và giữ reserve."
            ),
        ),
        PaymentRailRiskItem(
            railCode="COD_MARKETPLACE",
            railNameVi="COD / Sàn TMĐT (Đọng vốn lưu động)",
            riskLevel="HIGH" if safe_req.yellowExposureVnd > 0 else "MEDIUM",
            analysisVi=(
                f"Chu kỳ quyết toán bình quân {safe_req.avgSettlementDays:.2f} ngày; "
                f"yellowExposureVnd = {_format_vnd(safe_req.yellowExposureVnd)}, có {safe_req.inTransitCount} đơn IN_TRANSIT "
                "(tách bạch hoàn toàn khỏi thất thoát, khóa khiếu nại đến hết ngày ân hạn). "
                "Khuyến khích chuyển bớt COD sang trả trước qua EcomPay / MerchantQR để giảm đọng vốn."
            ),
        ),
        PaymentRailRiskItem(
            railCode="QR_BANK_TRANSFER",
            railNameVi="QR / Chuyển khoản thường (Unmatched Mapping & AML Non-Sales)",
            riskLevel="HIGH" if (aml_count > 0 or non_sales_pct >= 5.0) else "LOW",
            analysisVi=(
                f"Dòng tiền non-sales chiếm {non_sales_pct:.2f}% tổng sao kê (góp vốn ngoài bán hàng: {_format_vnd(cap_inj)}, "
                f"amlSignalCount = {aml_count}). Bắt buộc tách khỏi Verified Revenue và gắn cờ xác minh nguồn cho bộ phận tuân thủ "
                "(Agent không tự kết luận rửa tiền); nên dùng VietQR động theo đơn để giảm lỗi unmatched."
            ),
        ),
    ]

    gaps = [
        "Biểu phí merchant chính thức của ví/cổng ngoài (MoMo, VNPay, OnePay): [Không công bố — theo hợp đồng], không dùng số sandbox để suy ra phí thật.",
        "SLA quyết toán T+N, định dạng file/API đối soát và phạm vi miễn 'Zero Fee' QR 2026 của VPBank: [Assumption].",
    ]
    if missing_data_flag or len(safe_req.channelBreakdown) == 0:
        gaps.insert(
            0,
            "Thiếu dữ liệu chi tiết theo kênh hoặc biểu phí đối tác chưa công bố: hệ thống thừa nhận rõ giới hạn dữ liệu, không bịa số.",
        )

    exec_summary = (
        f"Merchant {safe_req.merchantId} ({safe_req.businessTypeLabel}) đạt matchRate {safe_req.matchRate:.2f}% "
        f"trên {safe_req.totalOrdersCount} đơn (doanh thu {_format_vnd(safe_req.totalRevenueVnd)}, "
        f"openExposureVnd = {_format_vnd(safe_req.openExposureVnd)}, non-sales {non_sales_pct:.2f}%). "
        "Khuyến nghị ưu tiên xử lý các khoản phơi nhiễm quá hạn/thu trùng theo quy trình Propose-Only (Maker-Checker), "
        "tách bạch dòng non-sales khỏi Verified Revenue và chuẩn hóa thu hộ qua VPBank MerchantQR / EcomPay (theo bảng so sánh §6.3)."
    )

    response = ChannelAdviceResponse(
        merchantId=safe_req.merchantId,
        asOfDate=safe_req.asOfDate,
        proposalStatus="PROPOSED",
        guardrailBlocked=False,
        guardrailCode="MISSING_DATA_NO_HALLUCINATION" if missing_data_flag else None,
        guardrailMessageVi=(
            "Đã phát hiện yêu cầu hỏi thông số chưa công bố hoặc thiếu dữ liệu kênh — hệ thống ghi nhận rõ [Assumption] / [Không công bố], không bịa số."
            if missing_data_flag
            else None
        ),
        executiveSummaryVi=exec_summary,
        channelRecommendations=channel_recs,
        threePaymentRailsRisk=rails,
        primaryRecommendationIsVpbank=False,
        vpbankAlternatives=_build_deterministic_vpbank_alternatives(safe_req),
        dataGapsAndAssumptions=gaps,
        modelUsed="deterministic-fallback",
        cached=False,
        fallbackUsed=True,
        latencyMs=latency_ms,
    )
    assert_zero_pii(response.model_dump())
    return response


def advise_channels(req: ChannelAdviceRequest, use_cache: bool = True) -> ChannelAdviceResponse:
    """Branch 2 (PRO): Channel Advisory + VPBank Alternative §6.3 + 5 Guardrails."""
    # Fail-closed Zero-PII check before anything else
    raw_dict = req.model_dump()
    safe_dict = mask_pii(raw_dict)
    assert_zero_pii(safe_dict)
    safe_req = ChannelAdviceRequest.model_validate(safe_dict)

    # Evaluate 5 hard guardrails pre-flight
    decision = evaluate_preflight_guardrails(safe_req)
    if decision.blocked:
        return _build_blocked_response(safe_req, decision)

    prompt_hash = hashlib.sha256(safe_req.userPrompt.encode("utf-8")).hexdigest()[:12]
    cache_key = (
        safe_req.merchantId,
        "channel_advisory",
        prompt_hash,
        safe_req.totalOrdersCount,
        safe_req.openExposureVnd,
    )
    if use_cache and cache_key in _ADVISORY_CACHE:
        _ADVISORY_CACHE.move_to_end(cache_key)
        hit = _ADVISORY_CACHE[cache_key]
        return hit.model_copy(update={"cached": True, "latencyMs": 0.1})

    load_dotenv(REPO_ROOT / ".env")
    load_dotenv(AI_DIR / ".env")
    api_key = os.getenv("GEMINI_API_KEY")

    if not api_key or api_key == "your_gemini_api_key_here":
        return build_deterministic_advisory_fallback(
            safe_req,
            missing_data_flag=decision.missing_data_flag,
            latency_ms=0.5,
        )

    model_name = MODEL_TIERS["PRO"]
    prompt = build_branch2_advisory_prompt(json.dumps(safe_dict, ensure_ascii=False))

    t0 = time.perf_counter()
    try:
        client = genai.Client(
            api_key=api_key,
            http_options={
                "timeout": PRO_TIMEOUT_MS,
                "retry_options": {"attempts": 1},
            },
        )
        interaction = client.interactions.create(
            model=model_name,
            system_instruction=BRANCH2_ADVISORY_SYSTEM_INSTRUCTION,
            input=prompt,
            response_format={
                "type": "text",
                "mime_type": "application/json",
                "schema": LlmChannelAdviceOutput.model_json_schema(),
            },
            store=False,
            timeout=PRO_TIMEOUT_SECONDS,
        )
        output_text = ""
        for item in reversed(interaction.outputs or []):
            if getattr(item, "type", None) == "text" and getattr(item, "text", None):
                output_text = item.text
                break
        if not output_text:
            raise ValueError("Empty text output from Gemini PRO")

        parsed = LlmChannelAdviceOutput.model_validate_json(output_text)
        validate_llm_advisory_output(parsed, safe_req)
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)

        response = ChannelAdviceResponse(
            merchantId=safe_req.merchantId,
            asOfDate=safe_req.asOfDate,
            proposalStatus="PROPOSED",
            guardrailBlocked=False,
            guardrailCode="MISSING_DATA_NO_HALLUCINATION" if decision.missing_data_flag else None,
            guardrailMessageVi=(
                "Đã áp dụng Guardrail #4: ghi nhận rõ dữ liệu thiếu / biểu phí chưa công bố với [Assumption]."
                if decision.missing_data_flag
                else None
            ),
            executiveSummaryVi=parsed.executive_summary_vi,
            channelRecommendations=parsed.channel_recommendations,
            threePaymentRailsRisk=parsed.three_payment_rails_risk,
            primaryRecommendationIsVpbank=parsed.primary_recommendation_is_vpbank,
            vpbankAlternatives=parsed.vpbank_alternatives,
            dataGapsAndAssumptions=parsed.data_gaps_and_assumptions,
            modelUsed=model_name,
            cached=False,
            fallbackUsed=False,
            latencyMs=elapsed_ms,
        )
    except Exception:
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        response = build_deterministic_advisory_fallback(
            safe_req,
            missing_data_flag=decision.missing_data_flag,
            latency_ms=elapsed_ms,
        )

    if use_cache:
        _cache_put(cache_key, response)
    return response

