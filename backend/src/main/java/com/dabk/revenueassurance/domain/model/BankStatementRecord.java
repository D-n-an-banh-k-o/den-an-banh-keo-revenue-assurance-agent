package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record BankStatementRecord(
        String statementLineId,
        String merchantId,
        String bankName,
        String accountNo,
        LocalDate bookingDate,
        long amountVnd,
        String counterparty,
        String description,
        String bankRef,
        String endToEndId
) {
}
