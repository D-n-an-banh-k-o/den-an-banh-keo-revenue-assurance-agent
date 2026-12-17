package com.dabk.revenueassurance.domain.model;

public record GlJournalRecord(
        String journalId,
        int lineNo,
        String merchantId,
        String orderId,
        String postedAt,
        String accountCode,
        long debitVnd,
        long creditVnd,
        String memo
) {
}
