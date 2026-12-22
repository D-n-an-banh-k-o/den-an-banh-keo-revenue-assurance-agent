"""Branch 2 (PRO): Channel Advisory, VPBank Alternative §6.3, LRU Cache & Deterministic Fallback."""

from __future__ import annotations

import hashlib
import json
import logging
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
    BRANCH2_TEMPERATURE,
    FAST_FAILOVER_TIMEOUT_MS,
    FAST_FAILOVER_TIMEOUT_SECONDS,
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

logger = logging.getLogger(__name__)

AI_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = AI_DIR.parent

MAX_ADVISORY_CACHE_SIZE: int = 128
_ADVISORY_CACHE: OrderedDict[tuple[str, str, str, str, int, int, int], ChannelAdviceResponse] = OrderedDict()
_MARKETPLACE_CHANNELS = {"TIKTOK", "SHOPEE", "SFOOD", "GRAB", "LAZADA"}


def clear_advisory_cache() -> None:
    """Clear in-memory Branch 2 cache (useful for testing)."""
    _ADVISORY_CACHE.clear()


def _cache_put(key: tuple[str, str, str, str, int, int, int], value: ChannelAdviceResponse) -> None:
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
    banking_app = "VPBank NEO / NEO Accept" if is_household else "VPBank NEOBiz"

    ecompay_comparison = (
        "Không phù hợp với Hộ kinh doanh không có kênh website (tránh phát sinh nhu cầu cổng quốc tế 700.000đ/MID/tháng); "
        "ưu tiên MerchantQR và SoftPOS trên VPBank NEO / NEO Accept."
        if (is_household and not has_web)
        else (
            "Phù hợp chuẩn hóa cổng thanh toán cho kênh WEB để VPBank trực tiếp làm acquirer xử lý tranh chấp thẻ và gom tiền về một đầu mối. "
            "Cổng nội địa miễn phí duy trì (0đ/tháng + 1.500đ/GD); theo nguyên tắc tối ưu chi phí, chỉ nên bật cổng quốc tế (700.000đ/MID/tháng) "
            "khi merchant có đủ doanh số thẻ quốc tế."
        )
    )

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
                f"Phù hợp thay thế chuyển khoản thường/QR tĩnh để tạo VietQR động theo đơn, chống giả bill, tự khớp giao dịch, "
                f"gom dòng tiền bán hàng về {banking_app} và tách bạch dòng tiền cá nhân/phi doanh thu."
            ),
            whatWouldMakeVpbankBetterVi=(
                "VPBank sẽ vượt trội rõ rệt khi công bố API webhook tự khớp mã đơn theo thời gian thực "
                "và xác nhận phạm vi miễn phí MDR trong gói Zero Fee SME 2026 [Assumption]."
            ),
        ),
        VpbankAlternativeItem(
            productId="EcomPay",
            productName="VPBank EcomPay (Cổng thanh toán trực tuyến)",
            fitForMerchant=has_web or not is_household,
            publicFee20260801=(
                "Thẻ ghi nợ nội địa 0,7%; quốc tế trong VN 1,4%–2,2%; ngoài VN 3,5%–3,8%. "
                "Cổng nội địa: miễn phí duy trì (0đ/tháng) + 1.500đ/GD. "
                "Cổng quốc tế: 700.000đ/MID/tháng + 2.500đ/GD (MPGS) hoặc 3.000đ/GD (Cybersource) "
                "(hiệu lực 01/08/2026 — [Vietnam Market Evidence — S14])."
            ),
            assumptionNotes=(
                "[Assumption] Chu kỳ quyết toán T+N và định dạng file/API đối soát EcomPay chưa công bố công khai; "
                "phí ví/cổng ngoài ghi nhận [Không công bố — theo hợp đồng], không gán cho VPBank."
            ),
            comparisonVi=ecompay_comparison,
            whatWouldMakeVpbankBetterVi=(
                "VPBank EcomPay sẽ vượt trội hơn cổng ngoài khi cam kết SLA quyết toán T+1/T+2 rõ ràng, "
                "cấp file/API đối soát chi tiết theo từng giao dịch và ưu đãi phí MID cổng quốc tế cho SME tăng trưởng [Assumption]."
            ),
        ),
        VpbankAlternativeItem(
            productId="SmartPOS",
            productName="VPBank POS / SmartPOS",
            fitForMerchant=(not is_household) and (pos_gmv >= 60_000_000),
            publicFee20260801=(
                "Thẻ ghi nợ nội địa 0,7%; quốc tế trong VN 1,2%–2,2%, ngoài VN 3,5%–3,8%; "
                "thuê POS 3G 160.000đ/tháng, SmartPOS 200.000đ/tháng (miễn nếu doanh số POS ≥ 60.000.000đ/tháng — S14)."
            ),
            assumptionNotes=(
                "[Assumption] Chu kỳ T+N chưa công bố công khai; điều kiện miễn thuê máy ≥ 60.000.000đ/tháng cần đối chiếu doanh số thực."
            ),
            comparisonVi=(
                "Phù hợp doanh nghiệp SME có quầy thu ngân giá trị thẻ cao; hiện doanh số POS sandbox chưa đạt ngưỡng 60.000.000đ/tháng "
                "nên cần tính phí thuê 200.000đ/tháng vào bài toán chi phí."
            ),
            whatWouldMakeVpbankBetterVi=(
                "SmartPOS sẽ kinh tế hơn khi doanh số quẹt thẻ tại quầy đạt từ 60.000.000đ/tháng để được miễn phí thuê máy 200.000đ/tháng, "
                "hoặc VPBank có gói miễn phí thuê thiết bị năm đầu cho SME gom dòng tiền về NEOBiz [Assumption]."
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
                "Lựa chọn chi phí cố định thấp nhất (50.000đ/tháng) trên điện thoại NFC qua VPBank NEO / NEO Accept "
                "cho Hộ kinh doanh hoặc điểm bán chưa muốn đầu tư máy POS cứng."
            ),
            whatWouldMakeVpbankBetterVi=(
                "SoftPOS sẽ vượt trội nhất khi VPBank miễn phí duy trì 50.000đ/tháng cho Hộ kinh doanh mở mới "
                "và đồng bộ hóa đơn điện tử/sổ thu chi ngay trên VPBank NEO [Assumption]."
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
    is_household = safe_req.isHousehold
    has_web = any(c.channelCode.upper() == "WEB" for c in safe_req.channelBreakdown)
    banking_app = "VPBank NEO / NEO Accept" if is_household else "VPBank NEOBiz"
    vpbank_target = "VPBank MerchantQR và SoftPOS (NEO Accept)" if (is_household and not has_web) else "VPBank MerchantQR và EcomPay (cổng nội địa 0đ/tháng)"

    channel_recs: list[ChannelRecommendationItem] = []
    for ch in safe_req.channelBreakdown:
        ch_upper = ch.channelCode.upper()
        is_marketplace = ch_upper in _MARKETPLACE_CHANNELS
        if ch.matchRate >= 95.0 and ch.openExposureVnd == 0:
            action = "GIU"
            rationale = (
                f"Kênh {ch.channelCode} đạt tỷ lệ khớp {ch.matchRate:.2f}%, không phát sinh phơi nhiễm mở (0đ), "
                f"quyết toán trung bình {ch.avgSettlementDays:.2f} ngày — tiếp tục duy trì và chuẩn hóa chứng từ."
            )
        elif is_marketplace:
            action = "GIU" if ch.matchRate >= 85.0 else "DOI"
            rationale = (
                f"Kênh sàn {ch.channelCode} đạt tỷ lệ khớp {ch.matchRate:.2f}% ({ch.exceptionCount} đơn ngoại lệ), "
                f"phí hiệu dụng {ch.effectiveFeeBps} bps (tổng khấu trừ {_format_vnd(ch.deductionsVnd)}). "
                f"Không gắn cổng thanh toán lên sàn; tập trung tối ưu đối soát phí sàn, kiểm soát khấu trừ chéo và kéo khách quen mua trực tiếp (D2C) qua {vpbank_target}."
            )
        elif ch.matchRate < 85.0 or ch.openExposureVnd != 0:
            action = "DOI"
            rationale = (
                f"Kênh {ch.channelCode} có tỷ lệ khớp {ch.matchRate:.2f}%, {ch.exceptionCount} đơn ngoại lệ, "
                f"phơi nhiễm mở {_format_vnd(ch.openExposureVnd)}, phí hiệu dụng {ch.effectiveFeeBps} bps — "
                f"đề xuất tối ưu luồng đối soát hoặc chuẩn hóa sang {vpbank_target} có mã tham chiếu theo đơn."
            )
        else:
            action = "GIU"
            rationale = (
                f"Kênh {ch.channelCode} đạt tỷ lệ khớp {ch.matchRate:.2f}% với phí hiệu dụng {ch.effectiveFeeBps} bps "
                f"(khấu trừ {_format_vnd(ch.deductionsVnd)}) — duy trì vận hành kèm theo dõi ngoại lệ."
            )
        channel_recs.append(
            ChannelRecommendationItem(
                channelCode=ch.channelCode,
                action=action,
                rationaleVi=rationale,
                kpiSnapshot=(
                    f"{ch.ordersCount} đơn • GMV {_format_vnd(ch.gmvVnd)} • "
                    f"tỷ lệ khớp {ch.matchRate:.2f}% • {ch.effectiveFeeBps} bps"
                ),
            )
        )

    channel_recs.append(
        ChannelRecommendationItem(
            channelCode="VPBANK_MERCHANT_QR",
            action="THEM",
            rationaleVi=(
                f"Đề xuất bổ sung VPBank MerchantQR (VietQR động theo đơn) để chống giả bill, tự động khớp tiền về, "
                f"tách bạch dòng tiền bán hàng và dòng phi doanh thu trên {banking_app}."
            ),
            kpiSnapshot="Biểu phí công khai 01/08/2026: 0,3% (Zero Fee 2026 có điều kiện [Assumption])",
        )
    )

    non_sales_pct = safe_req.salesVsNonSales.nonSalesSharePercent
    aml_count = safe_req.salesVsNonSales.amlSignalCount or safe_req.rmRiskSignals.amlSignalCount
    cap_inj = safe_req.salesVsNonSales.nonSalesCapitalInjectionVnd
    cb_count = safe_req.rmRiskSignals.chargebackCount

    if safe_req.redExposureVnd < 0:
        p1_abs_str = _format_vnd(abs(safe_req.redExposureVnd))
        card_analysis = (
            f"CẢNH BÁO ƯU TIÊN SỐ 1 (P1 — Tiền của khách hàng): Phát sinh thu thừa/giữ nhầm tiền khách {p1_abs_str} (giỏ Đỏ), "
            f"bắt buộc trình duyệt hoàn trả trong 24 giờ theo quy trình Maker-Checker (Propose-Only). "
            f"Ghi nhận {cb_count} ca chargeback; cần lưu đủ chứng từ giao hàng/hóa đơn để giảm rủi ro trích nợ ngược (representment) và giữ reserve."
        )
    else:
        card_analysis = (
            f"Ghi nhận {cb_count} ca chargeback và không có phơi nhiễm giỏ Đỏ (0đ). "
            "Cần lưu đủ chứng từ giao hàng/hóa đơn cho giao dịch thẻ để phòng rủi ro trích nợ ngược (representment) và chi phí dự phòng (reserve)."
        )

    cod_target_phrase = (
        "VPBank MerchantQR / SoftPOS cho khách mua trực tiếp tại quán hoặc đặt trực tiếp (D2C)"
        if (is_household and not has_web)
        else "trả trước qua VPBank EcomPay (cổng nội địa 0đ/tháng) / MerchantQR cho đơn website và khách quen D2C"
    )

    rails = [
        PaymentRailRiskItem(
            railCode="CARD_POS_ECOMP",
            railNameVi="Thẻ / POS / EcomPay (Chargeback & Representment)",
            riskLevel="HIGH" if (safe_req.redExposureVnd < 0 or cb_count > 0) else "MEDIUM",
            analysisVi=card_analysis,
        ),
        PaymentRailRiskItem(
            railCode="COD_MARKETPLACE",
            railNameVi="COD / Sàn TMĐT (Đọng vốn lưu động & Khấu trừ chéo)",
            riskLevel="HIGH" if safe_req.yellowExposureVnd > 0 else "MEDIUM",
            analysisVi=(
                f"Chu kỳ quyết toán bình quân {safe_req.avgSettlementDays:.2f} ngày; "
                f"phơi nhiễm giỏ Vàng {_format_vnd(safe_req.yellowExposureVnd)}, có {safe_req.inTransitCount} đơn đang trong hạn quyết toán IN_TRANSIT "
                "(tách bạch hoàn toàn khỏi thất thoát, khóa khiếu nại đến hết ngày ân hạn). "
                "Lưu ý rủi ro khấu trừ chéo (cross-deduction) phí vận chuyển/hoàn hàng/voucher trên sàn TMĐT; "
                f"khuyến khích kéo khách quen sang {cod_target_phrase} để giảm đọng vốn."
            ),
        ),
        PaymentRailRiskItem(
            railCode="QR_BANK_TRANSFER",
            railNameVi="QR / Chuyển khoản thường (Unmatched Mapping, Giả bill & AML Non-Sales)",
            riskLevel="HIGH" if (aml_count > 0 or non_sales_pct >= 5.0) else "LOW",
            analysisVi=(
                f"Dòng tiền phi doanh thu chiếm {non_sales_pct:.2f}% tổng sao kê (góp vốn ngoài bán hàng: {_format_vnd(cap_inj)}, "
                f"ghi nhận {aml_count} tín hiệu AML). Bắt buộc tách khỏi Doanh thu Xác thực (Verified Revenue) và gắn cờ xác minh nguồn cho bộ phận tuân thủ "
                "(Agent không tự kết luận rửa tiền); nên thay QR tĩnh bằng VPBank MerchantQR động theo đơn để chặn rủi ro giả bill/chỉnh sửa ảnh chuyển khoản và giảm lỗi không khớp mã đơn."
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

    p1_lead = (
        f"ƯU TIÊN SỐ 1 (P1 — Tiền của khách hàng): cần trình duyệt hoàn trả {_format_vnd(abs(safe_req.redExposureVnd))} trong 24 giờ (Propose-Only). "
        if safe_req.redExposureVnd < 0
        else ""
    )
    exec_summary = (
        f"{p1_lead}Merchant {safe_req.merchantId} ({safe_req.businessTypeLabel}) đạt tỷ lệ khớp {safe_req.matchRate:.2f}% "
        f"trên {safe_req.totalOrdersCount} đơn (doanh thu {_format_vnd(safe_req.totalRevenueVnd)}, "
        f"phơi nhiễm mở {_format_vnd(safe_req.openExposureVnd)}, dòng phi doanh thu {non_sales_pct:.2f}%). "
        f"Khuyến nghị ưu tiên xử lý ngoại lệ theo quy trình Propose-Only (Maker-Checker), "
        f"tách bạch dòng phi doanh thu khỏi Doanh thu Xác thực và chuẩn hóa thanh toán qua {vpbank_target} (theo bảng so sánh §6.3)."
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


def _invoke_gemini_once(
    api_key: str,
    model_name: str,
    prompt: str,
    timeout_ms: int,
    timeout_seconds: float,
) -> LlmChannelAdviceOutput:
    """Invoke Gemini Interactions API once (attempts=1, store=False) and parse strict JSON."""
    client = genai.Client(
        api_key=api_key,
        http_options={
            "timeout": timeout_ms,
            "retry_options": {"attempts": 1},
        },
    )
    interaction = client.interactions.create(
        model=model_name,
        system_instruction=BRANCH2_ADVISORY_SYSTEM_INSTRUCTION,
        input=prompt,
        generation_config={"temperature": BRANCH2_TEMPERATURE},
        response_format={
            "type": "text",
            "mime_type": "application/json",
            "schema": LlmChannelAdviceOutput.model_json_schema(),
        },
        store=False,
        timeout=timeout_seconds,
    )
    output_text = getattr(interaction, "output_text", None) or ""
    if not output_text and getattr(interaction, "outputs", None):
        for item in reversed(interaction.outputs):
            if getattr(item, "type", None) == "text" and getattr(item, "text", None):
                output_text = item.text
                break
    if not output_text:
        raise ValueError(f"Empty output_text from {model_name}")
    return LlmChannelAdviceOutput.model_validate_json(output_text)


def _ground_live_advisory_output(
    parsed: LlmChannelAdviceOutput,
    req: ChannelAdviceRequest,
) -> LlmChannelAdviceOutput:
    """Deterministically ground fixed S14 fees, international gateway threshold rule, HKD fit flags, evidence labels & QR/AML depth."""
    canonical_vpbank = {item.productId: item for item in _build_deterministic_vpbank_alternatives(req)}
    llm_by_id = {item.productId: item for item in parsed.vpbank_alternatives}

    is_household = req.isHousehold
    has_web = any(c.channelCode.upper() == "WEB" for c in req.channelBreakdown)
    pos_gmv = sum(c.gmvVnd for c in req.channelBreakdown if c.channelCode.upper() == "POS")
    hkd_low_pos = is_household and pos_gmv < 60_000_000

    grounded_vpbank: list[VpbankAlternativeItem] = []
    for prod_id in ("MerchantQR", "EcomPay", "SmartPOS", "SoftPOS"):
        base = canonical_vpbank[prod_id]
        llm_item = llm_by_id.get(prod_id)
        if llm_item is None:
            grounded_vpbank.append(base)
            continue

        fit = llm_item.fitForMerchant
        comparison = llm_item.comparisonVi.strip()
        if hkd_low_pos:
            if prod_id in ("MerchantQR", "SoftPOS"):
                fit = True
            elif prod_id == "SmartPOS":
                fit = False
                if "60" not in comparison and "200.000" not in comparison:
                    comparison = (
                        f"{comparison} Lưu ý: doanh số POS hiện tại ({_format_vnd(pos_gmv)}) dưới ngưỡng miễn 60.000.000đ/tháng "
                        "nên phí thuê máy 200.000đ/tháng chưa kinh tế so với SoftPOS (50.000đ/tháng)."
                    ).strip()
            elif prod_id == "EcomPay" and not has_web:
                fit = False
                comparison = base.comparisonVi

        if prod_id == "EcomPay" and fit:
            comp_lower = comparison.lower()
            if "700.000" not in comp_lower or "thẻ quốc tế" not in comp_lower or "0đ/tháng" not in comp_lower:
                comparison = (
                    f"{comparison} Cổng nội địa miễn phí duy trì (0đ/tháng + 1.500đ/GD); "
                    "theo nguyên tắc tối ưu chi phí, chỉ nên bật cổng quốc tế (700.000đ/MID/tháng) khi merchant có đủ doanh số thẻ quốc tế."
                ).strip()

        better_vi = (llm_item.whatWouldMakeVpbankBetterVi or "").strip() or base.whatWouldMakeVpbankBetterVi

        grounded_vpbank.append(
            VpbankAlternativeItem(
                productId=prod_id,
                productName=base.productName,
                fitForMerchant=fit,
                publicFee20260801=base.publicFee20260801,
                assumptionNotes=base.assumptionNotes,
                comparisonVi=comparison,
                whatWouldMakeVpbankBetterVi=better_vi,
            )
        )

    # Ground QR_BANK_TRANSFER rail to guarantee fake-bill, unmatched mapping & AML non-sales depth
    non_sales_pct = req.salesVsNonSales.nonSalesSharePercent
    aml_count = req.salesVsNonSales.amlSignalCount or req.rmRiskSignals.amlSignalCount
    cap_inj = req.salesVsNonSales.nonSalesCapitalInjectionVnd

    grounded_rails: list[PaymentRailRiskItem] = []
    for rail in parsed.three_payment_rails_risk:
        analysis = rail.analysisVi.strip()
        if rail.railCode == "QR_BANK_TRANSFER":
            lower_a = analysis.lower()
            additions: list[str] = []
            if "giả bill" not in lower_a and "chỉnh sửa ảnh" not in lower_a:
                additions.append(
                    "QR tĩnh tiềm ẩn rủi ro giả bill / chỉnh sửa ảnh chuyển khoản và lỗi không khớp mã đơn (unmatched mapping), "
                    "là lý do chính nên nâng cấp lên VPBank MerchantQR động theo đơn."
                )
            elif "unmatched" not in lower_a and "không khớp" not in lower_a:
                additions.append("Cần kiểm soát lỗi không khớp mã đơn (unmatched mapping) khi đối soát chuyển khoản thường.")

            if (aml_count > 0 or cap_inj > 0) and (
                ("verified revenue" not in lower_a and "doanh thu xác thực" not in lower_a)
                or "xác minh nguồn" not in lower_a
                or "không tự kết luận rửa tiền" not in lower_a
            ):
                additions.append(
                    f"Cảnh báo AML non-sales: dòng phi doanh thu chiếm {non_sales_pct:.2f}% sao kê "
                    f"(gồm {_format_vnd(cap_inj)} góp vốn ngoài bán hàng); bắt buộc tách khỏi Doanh thu Xác thực (Verified Revenue) "
                    "và gắn cờ xác minh nguồn cho bộ phận tuân thủ ngân hàng (Agent không tự kết luận rửa tiền)."
                )
            if additions:
                analysis = f"{analysis} {' '.join(additions)}".strip()
        grounded_rails.append(rail.model_copy(update={"analysisVi": analysis}))

    # Ground data_gaps_and_assumptions: strictly separate S14 01/08/2026 [Vietnam Market Evidence] vs [Assumption]
    cleaned_gaps: list[str] = []
    for gap in parsed.data_gaps_and_assumptions:
        gap_lower = gap.lower()
        if "01/08/2026" in gap_lower and "[assumption]" in gap_lower and "vietnam market evidence" not in gap_lower:
            continue
        cleaned_gaps.append(gap)

    canonical_vpbank_gap = (
        "Biểu phí công khai VPBank hiệu lực 01/08/2026 thuộc [Vietnam Market Evidence — S14]; "
        "riêng SLA quyết toán T+N, định dạng file/API đối soát và phạm vi miễn 'Zero Fee' SME 2026 chưa công bố → [Assumption]."
    )
    canonical_competitor_gap = (
        "Biểu phí merchant chính thức của ví/cổng ngoài (MoMo, VNPay, OnePay): [Không công bố — theo hợp đồng], "
        "không dùng số sandbox để suy ra phí thật."
    )
    if not any("vietnam market evidence" in g.lower() and "[assumption]" in g.lower() for g in cleaned_gaps):
        cleaned_gaps.insert(0, canonical_vpbank_gap)
    if not any("không công bố" in g.lower() for g in cleaned_gaps):
        cleaned_gaps.append(canonical_competitor_gap)

    return parsed.model_copy(
        update={
            "three_payment_rails_risk": grounded_rails,
            "vpbank_alternatives": grounded_vpbank,
            "data_gaps_and_assumptions": cleaned_gaps,
        }
    )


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
        safe_req.asOfDate,
        prompt_hash,
        len(safe_req.channelBreakdown),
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

    prompt = build_branch2_advisory_prompt(json.dumps(safe_dict, ensure_ascii=False))
    candidate_tiers = [
        (MODEL_TIERS["PRO"], PRO_TIMEOUT_MS, PRO_TIMEOUT_SECONDS),
        (MODEL_TIERS["FAST"], FAST_FAILOVER_TIMEOUT_MS, FAST_FAILOVER_TIMEOUT_SECONDS),
    ]

    t0 = time.perf_counter()
    response: ChannelAdviceResponse | None = None
    for model_name, timeout_ms, timeout_s in candidate_tiers:
        try:
            parsed = _invoke_gemini_once(
                api_key=api_key,
                model_name=model_name,
                prompt=prompt,
                timeout_ms=timeout_ms,
                timeout_seconds=timeout_s,
            )
            validate_llm_advisory_output(parsed, safe_req)
            parsed = _ground_live_advisory_output(parsed, safe_req)
            assert_zero_pii(parsed.model_dump())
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
            break
        except ValueError as exc:
            # Guardrail or schema validation failure — log Zero-PII reason and fall back deterministically
            safe_reason = str(mask_pii(str(exc)))[:120]
            logger.warning(
                "Branch2 validation failure on %s for %s: %s (%s)",
                model_name,
                safe_req.merchantId,
                type(exc).__name__,
                safe_reason,
            )
            break
        except Exception as exc:
            # Transient API / 503 / timeout error — log Zero-PII reason and try next tier if available
            logger.warning(
                "Branch2 API error on %s for %s: %s",
                model_name,
                safe_req.merchantId,
                type(exc).__name__,
            )
            continue

    if response is None:
        elapsed_ms = round((time.perf_counter() - t0) * 1000, 1)
        response = build_deterministic_advisory_fallback(
            safe_req,
            missing_data_flag=decision.missing_data_flag,
            latency_ms=elapsed_ms,
        )

    if use_cache:
        _cache_put(cache_key, response)
    return response
