package com.dabk.revenueassurance.domain.exception;

public class TenantForbiddenException extends RuntimeException {

    private final String activeMerchantId;
    private final String requestedMerchantId;

    public TenantForbiddenException(String activeMerchantId, String requestedMerchantId, String message) {
        super(message);
        this.activeMerchantId = activeMerchantId;
        this.requestedMerchantId = requestedMerchantId;
    }

    public String getActiveMerchantId() {
        return activeMerchantId;
    }

    public String getRequestedMerchantId() {
        return requestedMerchantId;
    }
}
