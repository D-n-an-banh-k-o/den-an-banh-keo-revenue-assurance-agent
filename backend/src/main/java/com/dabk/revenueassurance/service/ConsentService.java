package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.AuditLogEntryDto;
import com.dabk.revenueassurance.domain.dto.ConsentStatusResponseDto;
import com.dabk.revenueassurance.domain.dto.ConsentUpdateRequestDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse;
import com.dabk.revenueassurance.domain.dto.VerifiedRevenueResponseDto;
import com.dabk.revenueassurance.domain.exception.BadRequestException;
import com.dabk.revenueassurance.domain.exception.ConsentRequiredException;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.repository.AppStateRepository;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.PiiMasker;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService.Snapshot;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enforces Consent Checkpoint (Chốt chặn #4 — Luật BVDLCN 91/2025 & NĐ 356/2025)
 * and serves immutable INSERT-only Audit Trail queries (Chốt chặn #3).
 */
@Service
public class ConsentService {

    private static final String DEFAULT_PURPOSE = "VERIFIED_REVENUE_FINANCING";

    private final ReconciliationSnapshotService snapshotService;
    private final MerchantKpiService merchantKpiService;
    private final AppStateRepository appStateRepository;
    private final PiiMasker piiMasker;

    public ConsentService(
            ReconciliationSnapshotService snapshotService,
            MerchantKpiService merchantKpiService,
            AppStateRepository appStateRepository,
            PiiMasker piiMasker) {
        this.snapshotService = snapshotService;
        this.merchantKpiService = merchantKpiService;
        this.appStateRepository = appStateRepository;
        this.piiMasker = piiMasker;
    }

    public ConsentStatusResponseDto getConsentStatus(String merchantId) {
        requireKnownMerchant(merchantId);
        return appStateRepository.findLatestConsentByMerchant(merchantId)
                .orElse(new ConsentStatusResponseDto(
                        null,
                        merchantId,
                        false,
                        null,
                        DEFAULT_PURPOSE,
                        null,
                        "NOT_GRANTED"
                ));
    }

    @Transactional
    public ConsentStatusResponseDto updateConsent(String merchantId, ConsentUpdateRequestDto request) {
        requireKnownMerchant(merchantId);
        if (request == null || request.granted() == null) {
            throw new BadRequestException("Field 'granted' (true/false) is required.");
        }

        boolean granted = request.granted();
        String rawSigner = request.consentedBy() == null ? "" : request.consentedBy().strip().replaceAll("\\s+", " ");
        String signer = rawSigner.isEmpty() ? "" : piiMasker.maskFreeText(rawSigner);
        String purpose = (request.purpose() == null || request.purpose().isBlank())
                ? DEFAULT_PURPOSE
                : piiMasker.maskFreeText(request.purpose().strip());

        if (granted) {
            if (!Boolean.TRUE.equals(request.explicitConfirmed())) {
                throw new BadRequestException(
                        "Luật BVDLCN 91/2025 & NĐ 356/2025: Bắt buộc người dùng chủ động xác nhận (explicitConfirmed=true).");
            }
            if (signer.isEmpty()) {
                throw new BadRequestException("Bắt buộc nhập họ tên người xác nhận đồng thuận (consentedBy).");
            }
        } else if (signer.isEmpty()) {
            signer = appStateRepository.findLatestConsentByMerchant(merchantId)
                    .map(ConsentStatusResponseDto::consentedBy)
                    .filter(s -> s != null && !s.isBlank())
                    .orElse("Chủ tài khoản");
        }

        String now = OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String consentId = "CNS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String eventType = granted ? "CONSENT_GRANTED" : "CONSENT_REVOKED";

        appStateRepository.insertConsent(consentId, merchantId, granted, signer, purpose, now);

        String logId = "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        Map<String, Object> rawJson = new LinkedHashMap<>();
        rawJson.put("audit_id", logId);
        rawJson.put("consent_id", consentId);
        rawJson.put("merchant_id", merchantId);
        rawJson.put("action", eventType);
        rawJson.put("status_after", eventType);
        rawJson.put("consented_by", signer);
        rawJson.put("purpose", purpose);
        rawJson.put("account", PiiMasker.ACCOUNT_MASKED);

        appStateRepository.insertAuditLog(
                logId,
                merchantId,
                null,
                null,
                signer,
                signer,
                null,
                eventType,
                eventType,
                eventType,
                List.of(consentId, merchantId),
                (granted ? "Xác nhận chia sẻ" : "Thu hồi quyền chia sẻ") + " • " + PiiMasker.ACCOUNT_MASKED,
                granted ? "Mở khóa Verified Revenue" : "Khóa lại Verified Revenue",
                (granted ? "Cấp quyền Consent " : "Rút lại Consent ") + consentId + " cho mục đích " + purpose,
                rawJson,
                now
        );

        return new ConsentStatusResponseDto(
                consentId,
                merchantId,
                granted,
                signer,
                purpose,
                now,
                eventType
        );
    }

    public VerifiedRevenueResponseDto getVerifiedRevenue(String merchantId) {
        ConsentStatusResponseDto consent = getConsentStatus(merchantId);
        if (!consent.consentGranted()) {
            throw new ConsentRequiredException(
                    merchantId,
                    "403 Forbidden: Chưa có sự đồng thuận (Consent) hợp lệ của merchant " + merchantId
                            + " để xuất Verified Revenue."
            );
        }

        MerchantDashboardResponse dashboard = merchantKpiService.getDashboard(merchantId, "accountant");
        var salesSummary = dashboard.kpi().salesVsNonSales();
        long netVerifiedRevenueVnd = salesSummary.salesBankInflowVnd()
                + Math.min(0L, dashboard.kpi().customerMoneyExposureVnd());
        return new VerifiedRevenueResponseDto(
                merchantId,
                dashboard.merchant().name(),
                dashboard.asOfDate(),
                consent.consentId(),
                consent.consentedBy(),
                consent.consentedAt(),
                salesSummary.salesGmvVnd(),
                salesSummary.salesBankInflowVnd(),
                netVerifiedRevenueVnd,
                salesSummary.nonSalesTotalAbsoluteVnd(),
                salesSummary.nonSalesCapitalInjectionVnd(),
                dashboard.kpi().customerMoneyExposureVnd(),
                salesSummary.salesOrdersCount(),
                dashboard.kpi().matchRate(),
                dashboard.kpi().settledMatchRate(),
                PiiMasker.ACCOUNT_MASKED,
                true
        );
    }

    public List<AuditLogEntryDto> getAuditLogs(String merchantId, String statusFilter, String queryFilter) {
        requireKnownMerchant(merchantId);
        return appStateRepository.findAuditLogsByMerchant(merchantId, statusFilter, queryFilter);
    }

    private void requireKnownMerchant(String merchantId) {
        Snapshot snapshot = snapshotService.getSnapshot();
        if (!snapshot.merchantsById().containsKey(merchantId)) {
            throw new ResourceNotFoundException("Merchant not found: " + merchantId);
        }
    }
}
