package com.dabk.revenueassurance.domain.dto;

public record AuthTokenResponseDto(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        AuthUserDto user
) {
}
