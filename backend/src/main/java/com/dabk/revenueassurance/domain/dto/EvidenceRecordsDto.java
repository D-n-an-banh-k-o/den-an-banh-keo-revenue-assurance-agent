package com.dabk.revenueassurance.domain.dto;

import java.util.List;

public record EvidenceRecordsDto(
        String orderId,
        String merchantId,
        String channelOrderRef,
        String providerCode,
        String methodCode,
        String contractId,
        List<String> paymentIds,
        List<String> settlementIds,
        List<String> bankStatementIds,
        List<String> shipmentIds,
        List<String> refundIds,
        String arOrderId,
        List<String> glJournalIds,
        List<String> ticketIds,
        boolean piiMasked,
        String buyerNameMasked,
        String buyerPhoneMasked,
        String shipAddressMasked,
        String accountMasked,
        String maskedEvidenceSummary
) {
}
