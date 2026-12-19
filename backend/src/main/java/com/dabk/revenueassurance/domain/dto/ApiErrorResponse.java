package com.dabk.revenueassurance.domain.dto;

public record ApiErrorResponse(
        int status,
        String code,
        String message,
        String merchantId,
        String orderId,
        Integer requiredLevels
) {
}
