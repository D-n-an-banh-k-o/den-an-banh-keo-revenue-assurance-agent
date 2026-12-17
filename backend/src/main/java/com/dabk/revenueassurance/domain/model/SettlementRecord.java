package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record SettlementRecord(
        String settlementId,
        String merchantId,
        String providerCode,
        LocalDate settlementDate,
        String status,
        long grossCreditVnd,
        long grossDebitVnd,
        long netVnd,
        String bankReference,
        String bankAccountNo
) {
}
