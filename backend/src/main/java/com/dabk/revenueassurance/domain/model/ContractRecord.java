package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record ContractRecord(
        String contractId,
        String merchantId,
        String railCode,
        String providerCode,
        String methodCode,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        int percentBps,
        long fixedFeeVnd,
        int commissionBps,
        int paymentFeeBps,
        int withholdingBps,
        int slaBusinessDays,
        int cutoffHour
) {
    public boolean isEffectiveOn(LocalDate txnDate) {
        if (txnDate.isBefore(effectiveFrom)) {
            return false;
        }
        return effectiveTo == null || !txnDate.isAfter(effectiveTo);
    }
}
