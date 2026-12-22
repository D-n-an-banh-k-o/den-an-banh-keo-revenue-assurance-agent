package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse;
import com.dabk.revenueassurance.domain.dto.OrderDetailResponse;
import com.dabk.revenueassurance.domain.exception.TenantForbiddenException;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Spring Boot (:8080) -> FastAPI AI Service (:8001) proxy for Branch 1 (Explain) & Branch 2 (Channel Advisory).
 * Enforces that Frontend never calls :8001 directly; all inputs are already PII-masked & deterministic.
 */
@Service
public class AiProxyService {

    private static final Logger log = LoggerFactory.getLogger(AiProxyService.class);
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE = new ParameterizedTypeReference<>() {};

    private final OrderEvidenceService orderEvidenceService;
    private final MerchantKpiService merchantKpiService;
    private final ConsentService consentService;
    private final RestClient restClient;

    public AiProxyService(
            OrderEvidenceService orderEvidenceService,
            MerchantKpiService merchantKpiService,
            ConsentService consentService,
            @Value("${app.ai.base-url:http://localhost:8001}") String aiBaseUrl) {
        this.orderEvidenceService = orderEvidenceService;
        this.merchantKpiService = merchantKpiService;
        this.consentService = consentService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(70));
        this.restClient = RestClient.builder()
                .baseUrl(aiBaseUrl)
                .requestFactory(factory)
                .build();
    }

    public Map<String, Object> explainOrder(String merchantId, String orderId, String viewMode) {
        String normalizedMode = "owner".equalsIgnoreCase(viewMode) ? "owner" : "accountant";
        OrderDetailResponse detail = orderEvidenceService.getOrderDetail(merchantId, orderId);
        Map<String, Object> dynamicContext = orderEvidenceService.buildAiExplainDynamicContext(merchantId, orderId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", detail.orderId());
        payload.put("merchantId", detail.merchantId());
        payload.put("merchantName", detail.merchantName());
        payload.put("viewMode", normalizedMode);
        payload.put("rootCauseCode", detail.rootCauseCode());
        payload.put("rootCauseLabelVi", detail.rootCauseLabelVi());
        payload.put("priorityTier", detail.priorityTier());
        payload.put("openExposureVnd", detail.openExposureVnd());
        payload.put("gmvVnd", detail.gmvVnd());
        payload.put("customerPayableVnd", detail.customerPayableVnd());
        payload.put("contractualNetVnd", detail.contractualNetVnd());
        payload.put("actualSettledVnd", detail.actualSettledVnd());
        payload.put("expectedPayoutDate", detail.expectedPayoutDate());
        payload.put("graceDeadline", detail.graceDeadline());
        payload.put("graceNote", detail.graceNote());
        payload.put("isInTransit", detail.isInTransit());
        payload.put("isException", detail.isException());
        payload.put("approvalRequiredLevels", detail.approvalRequiredLevels());
        payload.put("changesBooks", detail.changesBooks());
        payload.put("contractInfo", detail.contractInfo());
        payload.put("ownerTeamAndSla", detail.ownerTeamAndSla());
        payload.putAll(dynamicContext);
        payload.put("evidenceRecords", detail.evidenceRecords());

        try {
            Map<String, Object> aiResp = restClient.post()
                    .uri("/internal/explain")
                    .header("X-Active-Merchant-Id", merchantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(MAP_TYPE);
            if (aiResp != null) {
                return aiResp;
            }
        } catch (Exception ex) {
            log.warn("AI /internal/explain unavailable for {}/{}: {}", merchantId, orderId, ex.getClass().getSimpleName());
        }

        OrderDetailResponse.AiExplainBlockDto fallbackBlock =
                "owner".equals(normalizedMode) ? detail.aiExplainOwner() : detail.aiExplainAccountant();
        boolean noAction = "IN_TRANSIT".equals(detail.rootCauseCode()) || "NONE".equals(detail.rootCauseCode());
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("orderId", detail.orderId());
        fallback.put("merchantId", detail.merchantId());
        fallback.put("viewMode", normalizedMode);
        fallback.put("rootCauseCode", detail.rootCauseCode());
        fallback.put("priorityTier", detail.priorityTier());
        fallback.put("openExposureVnd", detail.openExposureVnd());
        fallback.put("expectedPayoutDate", detail.expectedPayoutDate());
        fallback.put("graceDeadline", detail.graceDeadline());
        fallback.put("isInTransit", detail.isInTransit());
        fallback.put("approvalRequiredLevels", detail.approvalRequiredLevels());
        fallback.put("changesBooks", detail.changesBooks());
        fallback.put("proposalStatus", noAction ? "NO_ACTION" : "PROPOSED");
        fallback.put("causeVi", fallbackBlock != null ? fallbackBlock.cause() : "");
        fallback.put("proposalVi", fallbackBlock != null ? fallbackBlock.proposal() : "");
        fallback.put("draftText", detail.draftText());
        fallback.put("evidenceRefs", collectAllEvidenceRefs(detail.evidenceRecords(), detail.orderId()));
        fallback.put("requiredAttachments", List.of());
        fallback.put("modelUsed", "backend-deterministic-fallback");
        fallback.put("cached", false);
        fallback.put("fallbackUsed", true);
        fallback.put("latencyMs", 0.5);
        return fallback;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getChannelRecommendation(String merchantId, String userPrompt) {
        MerchantDashboardResponse dash = merchantKpiService.getDashboard(merchantId, "accountant");
        MerchantDashboardResponse.MerchantOptionDto merchant = dash.merchant();
        MerchantDashboardResponse.DashboardKpiSummaryDto kpi = dash.kpi();
        Map<String, Object> dynamicContext = merchantKpiService.getChannelAdviceDynamicContext(merchantId);
        boolean consentGranted = consentService.getConsentStatus(merchantId).consentGranted();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("merchantId", merchant.merchantId());
        payload.put("activeMerchantId", merchant.merchantId());
        payload.put("merchantName", merchant.name());
        payload.put("businessTypeLabel", merchant.businessTypeLabel());
        payload.put("bankLabel", merchant.bankLabel());
        payload.put("isHousehold", merchant.isHousehold());
        payload.put("asOfDate", dash.asOfDate());
        payload.put("totalOrdersCount", kpi.totalOrdersCount());
        payload.put("totalRevenueVnd", kpi.totalRevenueVnd());
        payload.put("matchRate", kpi.matchRate());
        payload.put("effectiveFeeBps", kpi.effectiveFeeBps());
        payload.put("deductionsVnd", kpi.deductionsVnd());
        payload.put("avgSettlementDays", kpi.avgSettlementDays());
        payload.put("openExposureVnd", kpi.openExposureVnd());
        payload.put("redExposureVnd", kpi.redExposureVnd());
        payload.put("yellowExposureVnd", kpi.yellowExposureVnd());
        payload.put("greenAmountVnd", kpi.greenAmountVnd());
        payload.put("inTransitCount", kpi.greenCount());
        payload.put("channelBreakdown", kpi.channelBreakdown());
        payload.putAll(dynamicContext);
        payload.put("salesVsNonSales", kpi.salesVsNonSales());
        payload.put("rmRiskSignals", kpi.rmRiskSignals());
        payload.put("userPrompt", userPrompt == null ? "" : userPrompt);

        Map<String, Object> aiResp = null;
        try {
            aiResp = restClient.post()
                    .uri("/internal/channel-advice")
                    .header("X-Active-Merchant-Id", merchantId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(MAP_TYPE);
        } catch (HttpClientErrorException.Forbidden ex) {
            throw new TenantForbiddenException(
                    merchantId,
                    merchantId,
                    "403 Forbidden (Tenant Isolation): Truy vấn chéo merchant bị chặn bởi AI Guardrail #3.");
        } catch (Exception ex) {
            log.warn("AI /internal/channel-advice unavailable for {}: {}", merchantId, ex.getClass().getSimpleName());
        }

        // Build UI-compatible ChannelAdvisoryData enriched with live Branch 2 AI output
        List<Map<String, Object>> channelErrors = new ArrayList<>();
        if (kpi.channelBreakdown() != null) {
            for (MerchantDashboardResponse.ChannelKpiDto ch : kpi.channelBreakdown()) {
                double errPct = Math.max(0.0, Math.round((100.0 - ch.matchRate()) * 100.0) / 100.0);
                String barColor = errPct >= 15.0 ? "red" : (errPct >= 5.0 ? "amber" : "blue");
                Map<String, Object> metric = new LinkedHashMap<>();
                metric.put("channelLabel", ch.channelCode() + " (" + ch.exceptionCount() + "/" + ch.ordersCount() + " đơn lỗi • " + ch.effectiveFeeBps() + " bps)");
                metric.put("errorRatePercent", errPct);
                metric.put("barColor", barColor);
                channelErrors.add(metric);
            }
        }

        Long verifiedRevenueVnd = consentGranted
                ? consentService.getVerifiedRevenue(merchantId).netVerifiedRevenueVnd()
                : null;
        String nonSalesFilteredLabel = "Các dòng phi doanh thu";
        if (kpi.salesVsNonSales() != null) {
            Locale viLocale = Locale.forLanguageTag("vi-VN");
            long capInj = kpi.salesVsNonSales().nonSalesCapitalInjectionVnd();
            if (capInj > 0) {
                nonSalesFilteredLabel = String.format(
                        viLocale,
                        "%d dòng non-sales (%.2f%% sao kê, gồm %sđ góp vốn ngoài bán hàng)",
                        kpi.salesVsNonSales().nonSalesCount(),
                        kpi.salesVsNonSales().nonSalesSharePercent(),
                        formatThousandsDot(capInj)
                );
            } else {
                nonSalesFilteredLabel = String.format(
                        viLocale,
                        "%d dòng non-sales (%.2f%% sao kê)",
                        kpi.salesVsNonSales().nonSalesCount(),
                        kpi.salesVsNonSales().nonSalesSharePercent()
                );
            }
        }

        List<Map<String, Object>> vpbankProducts = new ArrayList<>();
        String aiRecommendation = "Hệ thống đã tổng hợp KPI kênh từ Engine và sẵn sàng đề xuất chuyển đổi VPBank Alternative (§6.3).";
        boolean guardrailBlocked = aiResp != null && Boolean.TRUE.equals(aiResp.get("guardrailBlocked"));
        if (aiResp != null) {
            Object exec = aiResp.get("executiveSummaryVi");
            if (exec != null && !exec.toString().isBlank()) {
                aiRecommendation = exec.toString();
            }
            Object alts = aiResp.get("vpbankAlternatives");
            if (!guardrailBlocked && alts instanceof List<?> altList) {
                for (Object itemObj : altList) {
                    if (itemObj instanceof Map<?, ?> rawItem) {
                        Map<String, Object> card = new LinkedHashMap<>();
                        String prodId = String.valueOf(rawItem.get("productId"));
                        boolean fit = Boolean.TRUE.equals(rawItem.get("fitForMerchant"));
                        card.put("id", prodId);
                        card.put("name", String.valueOf(rawItem.get("productName")));
                        card.put("badge", fit ? "Phù hợp" : "Tham khảo §6.3");
                        card.put("feeHighlight", String.valueOf(rawItem.get("publicFee20260801")));
                        card.put("feeSubtext", String.valueOf(rawItem.get("assumptionNotes")));
                        card.put("description", String.valueOf(rawItem.get("comparisonVi")));
                        card.put("whatWouldMakeVpbankBetterVi", rawItem.get("whatWouldMakeVpbankBetterVi"));
                        vpbankProducts.add(card);
                    }
                }
            }
        }

        if (!guardrailBlocked && vpbankProducts.isEmpty()) {
            boolean hasWeb = kpi.channelBreakdown() != null && kpi.channelBreakdown().stream()
                    .anyMatch(c -> "WEB".equalsIgnoreCase(c.channelCode()));
            vpbankProducts.add(Map.of(
                    "id", "MerchantQR",
                    "name", "VPBank MerchantQR / QR Payment",
                    "badge", "Phù hợp",
                    "feeHighlight", "VietQR Pay 0,3% (S14 01/08/2026)",
                    "feeSubtext", "[Assumption] Zero Fee 2026 chưa nêu rõ khoản miễn; SLA/API đối soát chưa công bố.",
                    "description", "Tạo VietQR động theo đơn, chống giả bill và tự khớp giao dịch.",
                    "whatWouldMakeVpbankBetterVi", "Công bố rõ phạm vi miễn phí Zero Fee 2026 và cung cấp webhook đối soát tự động [Assumption]."));
            vpbankProducts.add(Map.of(
                    "id", "EcomPay",
                    "name", "VPBank EcomPay (Cổng trực tuyến)",
                    "badge", (!merchant.isHousehold() || hasWeb) ? "Phù hợp" : "Tham khảo §6.3",
                    "feeHighlight", "Nội địa 0đ/tháng + 1.500đ/GD; Quốc tế 700.000đ/MID/tháng",
                    "feeSubtext", "[Assumption] Chu kỳ quyết toán T+N & API đối soát chưa công bố.",
                    "description", "Chỉ bật cổng quốc tế khi có đủ doanh số thẻ quốc tế để bù phí duy trì cố định.",
                    "whatWouldMakeVpbankBetterVi", "Cam kết SLA T+N rõ ràng và cung cấp API bảng kê chuẩn giúp tự đối soát [Assumption]."));
            vpbankProducts.add(Map.of(
                    "id", "SmartPOS",
                    "name", "VPBank POS / SmartPOS",
                    "badge", "Tham khảo §6.3",
                    "feeHighlight", "Nội địa 0,7%; thuê 200.000đ/tháng (miễn ≥ 60tr/tháng — S14)",
                    "feeSubtext", "[Assumption] Chu kỳ quyết toán T+N chưa công bố.",
                    "description", "Phù hợp quầy thu ngân SME có doanh số thẻ cao.",
                    "whatWouldMakeVpbankBetterVi", "Mở rộng ngưỡng miễn phí thuê thiết bị và đồng bộ tự động sao kê POS về NEOBiz [Assumption]."));
            vpbankProducts.add(Map.of(
                    "id", "SoftPOS",
                    "name", "VPBank SoftPOS (Tap to Phone / NEO Accept)",
                    "badge", merchant.isHousehold() ? "Phù hợp" : "Tham khảo §6.3",
                    "feeHighlight", "MDR thẻ như POS; duy trì 50.000đ/tháng (miễn ≥ 100tr/tháng — S14)",
                    "feeSubtext", "[Assumption] Chu kỳ T+N chưa công bố.",
                    "description", "Chi phí cố định thấp nhất cho Hộ kinh doanh / điểm bán nhỏ.",
                    "whatWouldMakeVpbankBetterVi", "Miễn phí duy trì cho hộ kinh doanh gom dòng tiền về tài khoản VPBank và hỗ trợ xuất bảng kê định kỳ [Assumption]."));
        }

        String bankingApp = merchant.isHousehold() ? "VPBank NEO / NEO Accept" : "VPBank NEOBiz";
        String neobizNote = merchant.isHousehold()
                ? "Tách bạch doanh thu quán ăn khỏi chi tiêu cá nhân bằng VPBank MerchantQR & SoftPOS trên " + bankingApp + "."
                : "Gom dòng tiền bán hàng từ " + merchant.bankLabel() + " về " + bankingApp
                        + " kết hợp MerchantQR / EcomPay (cổng nội địa 0đ/tháng + 1.500đ/GD) để tự động khớp đối soát.";

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("merchantId", merchant.merchantId());
        result.put("nonSalesFilteredLabel", nonSalesFilteredLabel);
        result.put("verifiedRevenueVnd", verifiedRevenueVnd);
        result.put("channelErrors", channelErrors);
        result.put("aiRecommendation", aiRecommendation);
        result.put("vpbankProducts", vpbankProducts);
        result.put("neobizMigrationNote", neobizNote);
        if (aiResp != null) {
            result.put("threePaymentRailsRisk", aiResp.get("threePaymentRailsRisk"));
            result.put("channelRecommendations", aiResp.get("channelRecommendations"));
            result.put("dataGapsAndAssumptions", aiResp.get("dataGapsAndAssumptions"));
            result.put("modelUsed", aiResp.get("modelUsed"));
            result.put("cached", aiResp.get("cached"));
            result.put("fallbackUsed", aiResp.get("fallbackUsed"));
            result.put("latencyMs", aiResp.get("latencyMs"));
            result.put("guardrailBlocked", aiResp.get("guardrailBlocked"));
            result.put("guardrailCode", aiResp.get("guardrailCode"));
            result.put("guardrailMessageVi", aiResp.get("guardrailMessageVi"));
        } else {
            result.put("modelUsed", "backend-deterministic-fallback");
            result.put("cached", false);
            result.put("fallbackUsed", true);
            result.put("latencyMs", 0.5);
        }
        return result;
    }

    private List<String> collectAllEvidenceRefs(EvidenceRecordsDto ev, String orderId) {
        if (ev == null) {
            return List.of(orderId);
        }
        Set<String> refs = new LinkedHashSet<>();
        addNonBlank(refs, ev.orderId());
        addAllNonBlank(refs, ev.paymentIds());
        addAllNonBlank(refs, ev.shipmentIds());
        addAllNonBlank(refs, ev.refundIds());
        addAllNonBlank(refs, ev.settlementIds());
        addAllNonBlank(refs, ev.bankStatementIds());
        addAllNonBlank(refs, ev.glJournalIds());
        if (ev.arOrderId() != null && !ev.arOrderId().isBlank()) {
            refs.add("AR-" + ev.arOrderId().strip());
        }
        addAllNonBlank(refs, ev.ticketIds());
        if (refs.isEmpty()) {
            refs.add(orderId);
        }
        return List.copyOf(refs);
    }

    private void addAllNonBlank(Set<String> target, List<String> values) {
        if (values != null) {
            for (String v : values) {
                addNonBlank(target, v);
            }
        }
    }

    private void addNonBlank(Set<String> target, String value) {
        if (value != null && !value.isBlank()) {
            target.add(value.strip());
        }
    }

    private String formatThousandsDot(long amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.GERMAN);
        symbols.setGroupingSeparator('.');
        return new DecimalFormat("#,##0", symbols).format(amount);
    }
}

