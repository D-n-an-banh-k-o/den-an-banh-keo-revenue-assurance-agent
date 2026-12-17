package com.dabk.revenueassurance.domain.model;

import java.time.ZonedDateTime;

public record RefundRecord(
        String refundId,
        String paymentId,
        String orderId,
        String merchantId,
        String providerRefundId,
        ZonedDateTime requestedAt,
        ZonedDateTime completedAt,
        String status,
        long amountVnd,
        String reasonCode
) {
}
