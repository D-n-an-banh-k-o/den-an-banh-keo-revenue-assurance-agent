package com.dabk.revenueassurance.domain.model;

import java.time.ZonedDateTime;

public record OrderRecord(
        String orderId,
        String merchantId,
        String channelCode,
        String channelOrderRef,
        ZonedDateTime orderTime,
        String fulfillmentStatus,
        ZonedDateTime promiseDeliverBy,
        ZonedDateTime deliveredAt,
        String omsPaymentStatus,
        String omsSettlementStatus,
        long gmvVnd,
        long discountMerchantVnd,
        long discountPlatformVnd,
        long shippingCustomerVnd,
        long shippingMerchantVnd,
        long sellerBasisVnd,
        long customerPayableVnd,
        int vatRateBps
) {
}
