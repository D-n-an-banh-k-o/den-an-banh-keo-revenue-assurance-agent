package com.dabk.revenueassurance.domain.model;

public record ArSubledgerRecord(
        String merchantId,
        String orderId,
        long invoiceArVnd,
        long vatAmountVnd,
        long revenue511Vnd,
        long feeBookedVnd,
        long commissionBookedVnd,
        long withholdingBookedVnd,
        long shippingExpenseBookedVnd,
        long bankBookedVnd,
        long cashBookedVnd,
        long openArVnd,
        long liability3387Vnd
) {
}
