package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.ApprovalActionResponseDto;
import com.dabk.revenueassurance.domain.dto.ApproveOrderRequestDto;
import com.dabk.revenueassurance.domain.dto.CreateApprovalRequestDto;
import com.dabk.revenueassurance.security.ApprovalGuardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchants/{merchantId}/approvals")
@Tag(name = "Approvals State Machine", description = "Multi-step Maker-Checker workflow PROPOSED -> PENDING_SECOND_APPROVAL -> APPROVED_SIMULATED (MS4-01)")
public class ApprovalController {

    private final ApprovalGuardService approvalGuardService;

    public ApprovalController(ApprovalGuardService approvalGuardService) {
        this.approvalGuardService = approvalGuardService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Create Propose-Only approval proposal (409 on IN_TRANSIT / NONE)")
    public ApprovalActionResponseDto createProposal(
            @PathVariable String merchantId,
            @RequestBody CreateApprovalRequestDto request) {
        return approvalGuardService.createProposal(merchantId, request);
    }

    @PostMapping("/{requestId}/approve")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Advance Maker-Checker approval step 1 or step 2 (409 on missing/duplicate checker)")
    public ApprovalActionResponseDto approveStep(
            @PathVariable String merchantId,
            @PathVariable String requestId,
            @RequestBody(required = false) ApproveOrderRequestDto request) {
        return approvalGuardService.advanceApproval(merchantId, requestId, request);
    }

    @PostMapping("/{requestId}/reject")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "Reject an approval proposal and log to immutable audit_logs")
    public ApprovalActionResponseDto rejectProposal(
            @PathVariable String merchantId,
            @PathVariable String requestId,
            @RequestBody(required = false) ApproveOrderRequestDto request) {
        return approvalGuardService.rejectApproval(merchantId, requestId, request);
    }
}
