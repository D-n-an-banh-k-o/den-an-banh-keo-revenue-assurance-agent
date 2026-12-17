package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.MerchantDashboardResponse;
import com.dabk.revenueassurance.domain.dto.MerchantExceptionListResponse;
import com.dabk.revenueassurance.service.MerchantKpiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchants/{merchantId}")
@Tag(name = "Merchant KPI & Exceptions", description = "KPI Dashboard & Customer-Money-First Exception Queue (MS3-01)")
public class MerchantController {

    private final MerchantKpiService merchantKpiService;

    public MerchantController(MerchantKpiService merchantKpiService) {
        this.merchantKpiService = merchantKpiService;
    }

    @GetMapping("/dashboard")
    @Operation(summary = "KPI Dashboard, 3 Action Buckets & Non-Sales Separation (requires matching X-Active-Merchant-Id)")
    public MerchantDashboardResponse getDashboard(
            @PathVariable String merchantId,
            @RequestParam(name = "view_mode", defaultValue = "accountant") String viewMode) {
        return merchantKpiService.getDashboard(merchantId, viewMode);
    }

    @GetMapping("/exceptions")
    @Operation(summary = "Prioritized exception queue (P1 Customer Money first, IN_TRANSIT separated) with masked evidence_records")
    public MerchantExceptionListResponse getExceptions(
            @PathVariable String merchantId,
            @RequestParam(required = false) String bucket,
            @RequestParam(name = "priority_tier", required = false) String priorityTier,
            @RequestParam(name = "root_cause_code", required = false) String rootCauseCode,
            @RequestParam(required = false) String channel) {
        return merchantKpiService.getExceptions(merchantId, bucket, priorityTier, rootCauseCode, channel);
    }
}
