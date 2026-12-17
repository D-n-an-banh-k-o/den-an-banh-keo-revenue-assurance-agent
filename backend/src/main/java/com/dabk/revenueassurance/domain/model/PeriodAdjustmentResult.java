package com.dabk.revenueassurance.domain.model;

public record PeriodAdjustmentResult(
        String lineId,
        String settlementId,
        String merchantId,
        String providerCode,
        long amountVnd,
        String description
) {
}
