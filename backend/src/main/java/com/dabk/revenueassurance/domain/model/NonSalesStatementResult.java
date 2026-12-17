package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record NonSalesStatementResult(
        String statementLineId,
        String merchantId,
        String category,
        LocalDate bookingDate,
        long amountVnd,
        boolean amlSignal,
        String counterparty,
        String description
) {
}
