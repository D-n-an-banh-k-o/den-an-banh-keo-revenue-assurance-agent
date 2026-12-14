package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record AppendixAEntitlementResult(
        String orderId,
        String merchantId,
        String resolvedPaymentId,
        String contractId,
        String resolvedRailCode,
        boolean railIndeterminate,
        boolean railAssumedDomestic,
        boolean orderMappingMismatch,
        Long sellerBasisVnd,
        Long customerPayableVnd,
        Long processingFeeVnd,
        Long commissionVnd,
        Long payoutDeductionVnd,
        Long vatVnd,
        Long contractualNetVnd,
        Long exposureNetBasisVnd,
        LocalDate baseDate,
        LocalDate expectedPayoutDate,
        LocalDate graceDeadline,
        boolean inTransit,
        boolean overdue
) {
}
