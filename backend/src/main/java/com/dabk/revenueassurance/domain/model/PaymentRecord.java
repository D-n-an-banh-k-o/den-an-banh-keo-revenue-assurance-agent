package com.dabk.revenueassurance.domain.model;

import java.time.ZonedDateTime;

public record PaymentRecord(
        String paymentId,
        String merchantId,
        String orderId,
        String channelCode,
        String providerCode,
        String methodCode,
        String providerTxnId,
        String providerOrderRef,
        ZonedDateTime initiatedAt,
        ZonedDateTime completedAt,
        String status,
        long amountVnd,
        Long feeVnd,
        Long netVnd
) {
    public boolean isSuccessfulCaptureOrCodCollected() {
        if ("success".equals(status)) {
            return true;
        }
        return "COD".equals(methodCode) && "collected_by_carrier".equals(status);
    }
}
