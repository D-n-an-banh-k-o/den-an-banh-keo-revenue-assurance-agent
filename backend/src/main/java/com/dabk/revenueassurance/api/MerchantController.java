package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.AuditLogEntryDto;
import com.dabk.revenueassurance.domain.dto.ConsentStatusResponseDto;
import com.dabk.revenueassurance.domain.dto.ConsentUpdateRequestDto;
import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse;
import com.dabk.revenueassurance.domain.dto.MerchantExceptionListResponse;
import com.dabk.revenueassurance.domain.dto.VerifiedRevenueResponseDto;
import com.dabk.revenueassurance.service.ConsentService;
import com.dabk.revenueassurance.service.MerchantKpiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchants/{merchantId}")
@Tag(name = "Merchant KPI, Consent & Audit", description = "KPI Dashboard, Exceptions, Consent Checkpoint & Immutable Audit Logs (MS3-01 / MS4-01)")
public class MerchantController {

    private final MerchantKpiService merchantKpiService;
    private final ConsentService consentService;

    public MerchantController(
            MerchantKpiService merchantKpiService,
            ConsentService consentService) {
        this.merchantKpiService = merchantKpiService;
        this.consentService = consentService;
    }

    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "KPI Dashboard, 3 Action Buckets & Non-Sales Separation (requires matching X-Active-Merchant-Id)")
    public MerchantDashboardResponse getDashboard(
            @PathVariable String merchantId,
            @RequestParam(name = "view_mode", defaultValue = "accountant") String viewMode) {
        return merchantKpiService.getDashboard(merchantId, viewMode);
    }

    @GetMapping("/exceptions")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Prioritized exception queue (P1 Customer Money first, IN_TRANSIT separated) with masked evidence_records")
    public MerchantExceptionListResponse getExceptions(
            @PathVariable String merchantId,
            @RequestParam(required = false) String bucket,
            @RequestParam(name = "priority_tier", required = false) String priorityTier,
            @RequestParam(name = "root_cause_code", required = false) String rootCauseCode,
            @RequestParam(required = false) String channel) {
        return merchantKpiService.getExceptions(merchantId, bucket, priorityTier, rootCauseCode, channel);
    }

    @GetMapping("/consent")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Get current Consent Checkpoint status (default NOT_GRANTED)")
    public ConsentStatusResponseDto getConsentStatus(@PathVariable String merchantId) {
        return consentService.getConsentStatus(merchantId);
    }

    @PostMapping("/consent")
    @PreAuthorize("hasRole('OWNER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Grant or revoke Consent Checkpoint (Luật 91/2025 & NĐ 356/2025, explicit opt-in required)")
    public ConsentStatusResponseDto updateConsent(
            @PathVariable String merchantId,
            @RequestBody ConsentUpdateRequestDto request) {
        return consentService.updateConsent(merchantId, request);
    }

    @GetMapping("/verified-revenue")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Export Verified Revenue summary (blocked with 403 CONSENT_REQUIRED_403 until consent is granted)")
    public VerifiedRevenueResponseDto getVerifiedRevenue(@PathVariable String merchantId) {
        return consentService.getVerifiedRevenue(merchantId);
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Read-only immutable INSERT-only Audit Trail filtered by merchantId (0% PII)")
    public List<AuditLogEntryDto> getAuditLogs(
            @PathVariable String merchantId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q) {
        return consentService.getAuditLogs(merchantId, status, q);
    }
}
