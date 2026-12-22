package com.dabk.revenueassurance.domain.dto;

public record VerifiedRevenueResponseDto(
        String merchantId,
        String merchantName,
        String asOfDate,
        String consentId,
        String consentedBy,
        String consentedAt,
        long verifiedSalesGmvVnd,
        long verifiedSalesBankInflowVnd,
        long netVerifiedRevenueVnd,
        long excludedNonSalesAbsoluteVnd,
        long excludedCapitalInjectionVnd,
        long customerMoneyExposureVnd,
        int salesOrdersCount,
        double matchRate,
        double settledMatchRate,
        String accountMasked,
        boolean piiMasked
) {
}
