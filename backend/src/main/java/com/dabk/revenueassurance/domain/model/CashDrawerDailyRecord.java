package com.dabk.revenueassurance.domain.model;

import java.time.LocalDate;

public record CashDrawerDailyRecord(
        String merchantId,
        LocalDate businessDate,
        long expectedCashVnd,
        long countedCashVnd,
        long varianceVnd,
        String note
) {
}
