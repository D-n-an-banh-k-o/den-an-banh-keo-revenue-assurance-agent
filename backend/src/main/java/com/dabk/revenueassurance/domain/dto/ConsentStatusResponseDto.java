package com.dabk.revenueassurance.domain.dto;

public record ConsentStatusResponseDto(
        String consentId,
        String merchantId,
        boolean consentGranted,
        String consentedBy,
        String purpose,
        String consentedAt,
        String status
) {
}
