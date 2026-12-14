package com.dabk.revenueassurance.domain.model;

public record SettlementLineRecord(
        String lineId,
        String settlementId,
        String merchantId,
        String providerCode,
        String channelOrderRef,
        String providerTxnId,
        String lineType,
        long amountVnd
) {
}
