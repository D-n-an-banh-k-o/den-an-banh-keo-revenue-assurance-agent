package com.dabk.revenueassurance.domain.model;

public record MerchantRecord(
        String merchantId,
        String tradeName,
        String businessType,
        boolean vatRegistered,
        String bankName,
        String channels
) {
    public MerchantRecord(String merchantId, String businessType, boolean vatRegistered) {
        this(merchantId, merchantId, businessType, vatRegistered, "", "");
    }
}
