package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.ApprovalActionResponseDto;
import com.dabk.revenueassurance.domain.dto.ApproveOrderRequestDto;
import com.dabk.revenueassurance.domain.dto.OrderDetailResponse;
import com.dabk.revenueassurance.security.ApprovalGuardService;
import com.dabk.revenueassurance.service.OrderEvidenceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchants/{merchantId}/orders")
@Tag(name = "Order Evidence & Approval", description = "Deterministic Order Detail, Masked Evidence & Maker-Checker Approval (MS3-01 / MS4-01)")
public class OrderController {

    private final OrderEvidenceService orderEvidenceService;
    private final ApprovalGuardService approvalGuardService;

    public OrderController(
            OrderEvidenceService orderEvidenceService,
            ApprovalGuardService approvalGuardService) {
        this.orderEvidenceService = orderEvidenceService;
        this.approvalGuardService = approvalGuardService;
    }

    @GetMapping("/{orderId}")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Get deterministic order detail, evidence layers & masked evidence_records")
    public OrderDetailResponse getOrderDetail(
            @PathVariable String merchantId,
            @PathVariable String orderId) {
        return orderEvidenceService.getOrderDetail(merchantId, orderId);
    }

    @PostMapping("/{orderId}/approve")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Simulated Propose-Only approval enforcing 1-2 level Maker-Checker (409 on duplicate/missing approver2 or IN_TRANSIT)")
    public ApprovalActionResponseDto approveOrder(
            @PathVariable String merchantId,
            @PathVariable String orderId,
            @RequestBody(required = false) ApproveOrderRequestDto request) {
        return approvalGuardService.approveOrder(merchantId, orderId, request);
    }
}
