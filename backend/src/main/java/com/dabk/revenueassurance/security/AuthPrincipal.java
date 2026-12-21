package com.dabk.revenueassurance.security;

public record AuthPrincipal(
        String userId,
        String username,
        String displayName,
        String merchantId,
        String role,
        int tokenVersion,
        String jti
) {
}
