package com.dabk.revenueassurance.domain.dto;

public record TenantForbiddenErrorResponse(
        int status,
        String code,
        String message,
        String activeMerchantId,
        String requestedMerchantId
) {
}
