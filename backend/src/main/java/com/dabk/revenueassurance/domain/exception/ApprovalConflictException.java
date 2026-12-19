package com.dabk.revenueassurance.domain.exception;

public class ApprovalConflictException extends RuntimeException {

    private final String code;
    private final String merchantId;
    private final String orderId;
    private final int requiredLevels;

    public ApprovalConflictException(
            String code,
            String merchantId,
            String orderId,
            int requiredLevels,
            String message) {
        super(message);
        this.code = code;
        this.merchantId = merchantId;
        this.orderId = orderId;
        this.requiredLevels = requiredLevels;
    }

    public String getCode() {
        return code;
    }

    public String getMerchantId() {
        return merchantId;
    }

    public String getOrderId() {
        return orderId;
    }

    public int getRequiredLevels() {
        return requiredLevels;
    }
}
