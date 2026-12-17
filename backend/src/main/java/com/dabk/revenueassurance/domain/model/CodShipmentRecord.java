package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;
import java.time.ZonedDateTime;

public record CodShipmentRecord(
        String shipmentId,
        String orderId,
        String merchantId,
        String carrier,
        String trackingNo,
        ZonedDateTime deliveredAt,
        long codAmountVnd,
        long carrierFeeVnd,
        LocalDate expectedRemitDate,
        String remittanceStatus,
        ZonedDateTime remittedAt
) {
}
