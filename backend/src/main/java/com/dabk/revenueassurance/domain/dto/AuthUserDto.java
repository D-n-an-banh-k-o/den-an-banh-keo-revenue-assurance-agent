package com.dabk.revenueassurance.domain.dto;

public record AuthUserDto(
        String userId,
        String username,
        String displayName,
        String merchantId,
        String role
) {
}
