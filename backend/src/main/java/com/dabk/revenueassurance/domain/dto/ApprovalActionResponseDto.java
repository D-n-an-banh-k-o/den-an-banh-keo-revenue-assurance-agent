package com.dabk.revenueassurance.domain.dto;

public record ApprovalActionResponseDto(
        String requestId,
        String caseId,
        String merchantId,
        String orderId,
        String actionType,
        long amountVnd,
        boolean changesBooks,
        boolean affectsBooks,
        int requiredLevels,
        String status,
        String approver1,
        String approver2,
        String note,
        String auditLogId,
        String createdAt,
        String updatedAt
) {
}
