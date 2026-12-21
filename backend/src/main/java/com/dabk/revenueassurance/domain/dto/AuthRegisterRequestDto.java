package com.dabk.revenueassurance.domain.dto;

public record AuthRegisterRequestDto(
        String username,
        String password,
        String displayName,
        String merchantId,
        String role,
        String inviteCode
) {
}
