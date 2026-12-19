package com.dabk.revenueassurance.domain.exception;

public class ConsentRequiredException extends RuntimeException {

    private final String merchantId;

    public ConsentRequiredException(String merchantId, String message) {
        super(message);
        this.merchantId = merchantId;
    }

    public String getMerchantId() {
        return merchantId;
    }
}
