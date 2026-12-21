package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.AuthLoginRequestDto;
import com.dabk.revenueassurance.domain.dto.AuthRegisterRequestDto;
import com.dabk.revenueassurance.domain.dto.AuthTokenResponseDto;
import com.dabk.revenueassurance.domain.dto.AuthUserDto;
import com.dabk.revenueassurance.security.AuthPrincipal;
import com.dabk.revenueassurance.service.AuthService;
import com.dabk.revenueassurance.service.AuthService.AuthSessionResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication & JWT Lifecycle", description = "User/Password Login, Register, Refresh Rotation (Reuse Detection) & Immediate Revocation")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "dabk_refresh_token";

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a merchant account bound to merchantId + role (inviteCode required)")
    public ResponseEntity<AuthTokenResponseDto> register(@RequestBody AuthRegisterRequestDto request) {
        AuthSessionResult session = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.refreshTokenRaw(), session.refreshMaxAgeSeconds()).toString())
                .body(session.response());
    }

    @PostMapping("/login")
    @Operation(summary = "Login with username/password -> short-lived Access JWT + HttpOnly rotated Refresh Cookie")
    public ResponseEntity<AuthTokenResponseDto> login(@RequestBody AuthLoginRequestDto request) {
        AuthSessionResult session = authService.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.refreshTokenRaw(), session.refreshMaxAgeSeconds()).toString())
                .body(session.response());
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate Refresh Token + detect token reuse attacks (revokes token family & increments token_version)")
    public ResponseEntity<AuthTokenResponseDto> refresh(
            HttpServletRequest request,
            @RequestBody(required = false) Map<String, String> body) {
        String rawRefresh = extractRefreshToken(request, body);
        AuthSessionResult session = authService.refresh(rawRefresh);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.refreshTokenRaw(), session.refreshMaxAgeSeconds()).toString())
                .body(session.response());
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke current session family and blacklist current Access JWT jti immediately")
    public ResponseEntity<Map<String, String>> logout(
            @AuthenticationPrincipal AuthPrincipal principal,
            HttpServletRequest request,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
        String rawRefresh = extractRefreshToken(request, null);
        String rawAccess = (authHeader != null && authHeader.startsWith("Bearer "))
                ? authHeader.substring(7).strip()
                : null;
        authService.logout(principal, rawRefresh, rawAccess);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                .body(Map.of("status", "LOGGED_OUT_REVOKED"));
    }

    @PostMapping("/logout-all")
    @Operation(summary = "Revoke all Refresh Tokens and invalidate all active Access JWTs via token_version++")
    public ResponseEntity<Map<String, String>> logoutAll(@AuthenticationPrincipal AuthPrincipal principal) {
        authService.logoutAll(principal);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearRefreshCookie().toString())
                .body(Map.of("status", "ALL_SESSIONS_REVOKED"));
    }

    @GetMapping("/me")
    @Operation(summary = "Return authenticated user profile from Access JWT")
    public AuthUserDto me(@AuthenticationPrincipal AuthPrincipal principal) {
        return authService.getCurrentUser(principal);
    }

    private ResponseCookie buildRefreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(false) // local HTTP dev/demo (:5173 <-> :8080)
                .sameSite("Lax")
                .path("/api/auth")
                .maxAge(maxAgeSeconds)
                .build();
    }

    private ResponseCookie clearRefreshCookie() {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .sameSite("Lax")
                .path("/api/auth")
                .maxAge(0)
                .build();
    }

    private String extractRefreshToken(HttpServletRequest request, Map<String, String> body) {
        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if (REFRESH_COOKIE_NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    return c.getValue();
                }
            }
        }
        if (body != null && body.get("refreshToken") != null) {
            return body.get("refreshToken");
        }
        return null;
    }
}
