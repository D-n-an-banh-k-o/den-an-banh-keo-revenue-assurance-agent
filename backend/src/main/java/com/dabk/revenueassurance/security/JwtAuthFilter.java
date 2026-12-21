package com.dabk.revenueassurance.security;

import com.dabk.revenueassurance.domain.exception.UnauthorizedException;
import com.dabk.revenueassurance.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Verifies HS256 Bearer Access JWTs against cryptographic signature, expiration,
 * revoked_access_tokens blacklist, and app_users.token_version.
 * Registered exclusively inside SecurityConfig (never as a standalone Servlet filter).
 */
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTR = "DABK_AUTH_ERROR";
    private static final String LEGACY_HEADER = "X-Active-Merchant-Id";

    private final JwtTokenService jwtTokenService;
    private final AuthService authService;
    private final boolean requireJwt;

    public JwtAuthFilter(
            JwtTokenService jwtTokenService,
            AuthService authService,
            boolean requireJwt) {
        this.jwtTokenService = jwtTokenService;
        this.authService = authService;
        this.requireJwt = requireJwt;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (uri != null && (uri.equals("/api/auth/login")
                || uri.equals("/api/auth/register")
                || uri.equals("/api/auth/refresh"))) {
            filterChain.doFilter(request, response);
            return;
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String rawToken = authHeader.substring(7).strip();
            try {
                AuthPrincipal principal = jwtTokenService.verifyAccessToken(rawToken);
                if (!authService.isAccessTokenActive(principal)) {
                    throw new UnauthorizedException(
                            "AUTH_TOKEN_REVOKED_401",
                            "401 Unauthorized: Access Token đã bị thu hồi hoặc phiên đăng nhập đã hết hiệu lực."
                    );
                }
                setAuthentication(principal);
            } catch (UnauthorizedException ex) {
                SecurityContextHolder.clearContext();
                request.setAttribute(AUTH_ERROR_ATTR, ex);
            }
            filterChain.doFilter(request, response);
            return;
        }

        if (!requireJwt) {
            String legacyMerchant = request.getHeader(LEGACY_HEADER);
            if (legacyMerchant != null && !legacyMerchant.isBlank()) {
                AuthPrincipal legacyPrincipal = new AuthPrincipal(
                        "USR-LEGACY",
                        "legacy_tester",
                        "Legacy QA Header",
                        legacyMerchant.strip(),
                        "OWNER",
                        1,
                        "LEGACY"
                );
                setAuthentication(legacyPrincipal);
            }
        }

        filterChain.doFilter(request, response);
    }

    private void setAuthentication(AuthPrincipal principal) {
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + principal.role()));
        var auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
