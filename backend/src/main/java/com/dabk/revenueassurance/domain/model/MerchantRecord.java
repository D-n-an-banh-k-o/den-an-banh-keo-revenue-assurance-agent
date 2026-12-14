package com.dabk.revenueassurance.domain.model;

public record MerchantRecord(
        String merchantId,
        String businessType,
        boolean vatRegistered
) {
}
