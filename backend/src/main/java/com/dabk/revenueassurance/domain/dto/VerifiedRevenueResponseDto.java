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
        long excludedNonSalesAbsoluteVnd,
        long excludedCapitalInjectionVnd,
        int salesOrdersCount,
        double matchRate,
        String accountMasked,
        boolean piiMasked
) {
}
