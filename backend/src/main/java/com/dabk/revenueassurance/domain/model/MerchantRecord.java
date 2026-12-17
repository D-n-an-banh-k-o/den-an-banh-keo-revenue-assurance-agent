package com.dabk.revenueassurance.domain.model;

public record MerchantRecord(
        String merchantId,
        String tradeName,
        String businessType,
        boolean vatRegistered,
        String bankName,
        String channels
) {
}
