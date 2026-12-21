package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.AuthLoginRequestDto;
import com.dabk.revenueassurance.domain.dto.AuthRegisterRequestDto;
import com.dabk.revenueassurance.domain.dto.AuthTokenResponseDto;
import com.dabk.revenueassurance.domain.dto.AuthUserDto;
import com.dabk.revenueassurance.domain.exception.ApprovalConflictException;
import com.dabk.revenueassurance.domain.exception.BadRequestException;
import com.dabk.revenueassurance.domain.exception.UnauthorizedException;
import com.dabk.revenueassurance.repository.AppStateRepository;
import com.dabk.revenueassurance.repository.AuthRepository;
import com.dabk.revenueassurance.repository.AuthRepository.AppUserRow;
import com.dabk.revenueassurance.repository.AuthRepository.RefreshTokenRow;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.AuthPrincipal;
import com.dabk.revenueassurance.security.JwtTokenService;
import com.dabk.revenueassurance.security.PasswordHashService;
import com.dabk.revenueassurance.security.PiiMasker;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles User/Password authentication, Refresh Token Rotation with Reuse Detection,
 * and immediate Access + Refresh Token Revocation with immutable audit logging.
 */
@Service
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{3,40}$");
    private static final Set<String> ALLOWED_ROLES = Set.of("OWNER", "ACCOUNTANT", "CHECKER");

    public record AuthSessionResult(
            AuthTokenResponseDto response,
            String refreshTokenRaw,
            long refreshMaxAgeSeconds
    ) {
    }

    private final AuthRepository authRepository;
    private final AppStateRepository appStateRepository;
    private final ReconciliationSnapshotService snapshotService;
    private final PasswordHashService passwordHashService;
    private final JwtTokenService jwtTokenService;
    private final PiiMasker piiMasker;
    private final String invitePrefix;

    public AuthService(
            AuthRepository authRepository,
            AppStateRepository appStateRepository,
            ReconciliationSnapshotService snapshotService,
            PasswordHashService passwordHashService,
            JwtTokenService jwtTokenService,
            PiiMasker piiMasker,
            @Value("${app.auth.invite-prefix:DABK-}") String invitePrefix) {
        this.authRepository = authRepository;
        this.appStateRepository = appStateRepository;
        this.snapshotService = snapshotService;
        this.passwordHashService = passwordHashService;
        this.jwtTokenService = jwtTokenService;
        this.piiMasker = piiMasker;
        this.invitePrefix = invitePrefix;
    }

    @Transactional
    public AuthSessionResult register(AuthRegisterRequestDto request) {
        if (request == null) {
            throw new BadRequestException("Registration payload is required.");
        }
        String username = clean(request.username());
        String password = request.password() == null ? "" : request.password();
        String displayName = piiMasker.maskFreeText(clean(request.displayName()));
        String merchantId = clean(request.merchantId()).toUpperCase(Locale.ROOT);
        String role = clean(request.role()).toUpperCase(Locale.ROOT);
        String inviteCode = clean(request.inviteCode());

        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new BadRequestException("Username phải dài 3–40 ký tự (chữ, số, ., _, -).");
        }
        if (password.length() < 8) {
            throw new BadRequestException("Mật khẩu phải tối thiểu 8 ký tự.");
        }
        if (displayName.isEmpty()) {
            throw new BadRequestException("Họ tên hiển thị (displayName) là bắt buộc.");
        }
        if (!snapshotService.getSnapshot().merchantsById().containsKey(merchantId)) {
            throw new BadRequestException("Merchant không tồn tại: " + merchantId);
        }
        if (!ALLOWED_ROLES.contains(role)) {
            throw new BadRequestException("Vai trò chỉ chấp nhận: OWNER, ACCOUNTANT, CHECKER.");
        }
        String expectedInvite = invitePrefix + merchantId;
        if (!expectedInvite.equalsIgnoreCase(inviteCode)) {
            throw new BadRequestException("Mã mời (inviteCode) không hợp lệ cho merchant " + merchantId + ".");
        }
        if (authRepository.existsByUsername(username)) {
            throw new ApprovalConflictException(
                    "USERNAME_EXISTS_409",
                    merchantId,
                    null,
                    0,
                    "HTTP 409 Conflict: Tài khoản '" + username + "' đã tồn tại."
            );
        }

        String now = nowIsoVn();
        String userId = "USR-" + shortUuid();
        String passwordHash = passwordHashService.hashPassword(password);
        authRepository.insertUser(userId, username, passwordHash, displayName, merchantId, role, now);

        recordAuthAudit(
                merchantId,
                userId,
                displayName,
                "AUTH_REGISTERED",
                "Đăng ký tài khoản " + username + " (" + role + ")",
                "ACTIVE"
        );

        AppUserRow created = authRepository.findUserById(userId)
                .orElseThrow(() -> new IllegalStateException("Inserted user not found: " + userId));
        return createNewFamilySession(created);
    }

    @Transactional
    public AuthSessionResult login(AuthLoginRequestDto request) {
        if (request == null || request.username() == null || request.password() == null) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Thiếu tên đăng nhập hoặc mật khẩu.");
        }
        String username = clean(request.username());
        AppUserRow user = authRepository.findUserByUsername(username)
                .orElseThrow(() -> new UnauthorizedException(
                        "UNAUTHORIZED_401", "401 Unauthorized: Sai tên đăng nhập hoặc mật khẩu."));

        if (!"ACTIVE".equalsIgnoreCase(user.status())) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Tài khoản đang bị khóa.");
        }
        if (!passwordHashService.matches(request.password(), user.passwordHash())) {
            throw new UnauthorizedException(
                    "UNAUTHORIZED_401", "401 Unauthorized: Sai tên đăng nhập hoặc mật khẩu.");
        }

        recordAuthAudit(
                user.merchantId(),
                user.userId(),
                user.displayName(),
                "AUTH_LOGIN",
                "Đăng nhập thành công (" + user.username() + " • " + user.role() + ")",
                "ACTIVE"
        );

        return createNewFamilySession(user);
    }

    /**
     * Implements strict Refresh Token Rotation with Reuse Detection.
     * Uses noRollbackFor so reuse-triggered family revocation and audit logs persist even on 401.
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public AuthSessionResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Thiếu Refresh Token.");
        }
        String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken.strip());
        RefreshTokenRow existing = authRepository.findRefreshTokenByHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException(
                        "AUTH_TOKEN_REVOKED_401", "401 Unauthorized: Refresh Token không hợp lệ."));

        AppUserRow user = authRepository.findUserById(existing.userId())
                .orElseThrow(() -> new UnauthorizedException(
                        "UNAUTHORIZED_401", "401 Unauthorized: Tài khoản không tồn tại."));

        String now = nowIsoVn();
        if (existing.usedAt() != null) {
            // Token Reuse Attack detected: immediately revoke the entire family and invalidate all Access JWTs!
            authRepository.revokeFamily(existing.familyId(), now, "REUSE_DETECTED");
            authRepository.incrementTokenVersion(user.userId());
            recordAuthAudit(
                    user.merchantId(),
                    user.userId(),
                    user.displayName(),
                    "AUTH_REFRESH_REUSE_REVOKED",
                    "Phát hiện dùng lại Refresh Token đã xoay vòng (" + existing.tokenId() + ") — thu hồi toàn bộ chuỗi phiên.",
                    "REVOKED"
            );
            throw new UnauthorizedException(
                    "AUTH_TOKEN_REUSED_401",
                    "401 Unauthorized: Phát hiện Refresh Token đã được sử dụng trước đó. Toàn bộ phiên đã bị thu hồi."
            );
        }

        if (existing.revokedAt() != null) {
            throw new UnauthorizedException("AUTH_TOKEN_REVOKED_401", "401 Unauthorized: Refresh Token đã bị thu hồi.");
        }

        Instant expiresAt = OffsetDateTime.parse(existing.expiresAt(), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        if (!expiresAt.isAfter(Instant.now())) {
            authRepository.revokeFamily(existing.familyId(), now, "EXPIRED");
            throw new UnauthorizedException("AUTH_TOKEN_EXPIRED_401", "401 Unauthorized: Refresh Token đã hết hạn.");
        }

        if (!"ACTIVE".equalsIgnoreCase(user.status())) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Tài khoản đang bị khóa.");
        }

        // Rotate atomically
        String newTokenId = "RTK-" + shortUuid();
        int updated = authRepository.markRefreshTokenUsed(existing.tokenId(), now, newTokenId);
        if (updated == 0) {
            authRepository.revokeFamily(existing.familyId(), now, "CONCURRENT_REUSE");
            authRepository.incrementTokenVersion(user.userId());
            throw new UnauthorizedException(
                    "AUTH_TOKEN_REUSED_401",
                    "401 Unauthorized: Phiên làm mới bị xung đột, toàn bộ phiên đã bị thu hồi."
            );
        }

        String newRawRefresh = jwtTokenService.generateOpaqueRefreshToken();
        String newHash = jwtTokenService.sha256Hex(newRawRefresh);
        String newExpiresAt = OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .plusSeconds(jwtTokenService.getRefreshTtlSeconds())
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        authRepository.insertRefreshToken(newTokenId, existing.familyId(), user.userId(), newHash, newExpiresAt, now);

        var issuedAccess = jwtTokenService.issueAccessToken(
                user.userId(), user.username(), user.displayName(), user.merchantId(), user.role(), user.tokenVersion());

        return new AuthSessionResult(
                new AuthTokenResponseDto(
                        issuedAccess.token(),
                        "Bearer",
                        issuedAccess.expiresInSeconds(),
                        toUserDto(user)
                ),
                newRawRefresh,
                jwtTokenService.getRefreshTtlSeconds()
        );
    }

    @Transactional
    public void logout(AuthPrincipal principal, String rawRefreshToken, String rawAccessToken) {
        String now = nowIsoVn();
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            String hash = jwtTokenService.sha256Hex(rawRefreshToken.strip());
            authRepository.findRefreshTokenByHash(hash)
                    .ifPresent(row -> authRepository.revokeFamily(row.familyId(), now, "USER_LOGOUT"));
        }
        if (principal != null) {
            String expStr = OffsetDateTime.ofInstant(
                            jwtTokenService.extractExpiresAtUnchecked(rawAccessToken != null ? rawAccessToken : ""),
                            JdbcValueHelper.VN_ZONE)
                    .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            authRepository.insertRevokedAccessToken(principal.jti(), principal.userId(), expStr, now);
            recordAuthAudit(
                    principal.merchantId(),
                    principal.userId(),
                    principal.displayName(),
                    "AUTH_LOGOUT_REVOKED",
                    "Đăng xuất & thu hồi tức thì Access/Refresh Token (" + principal.username() + ")",
                    "REVOKED"
            );
        }
    }

    @Transactional
    public void logoutAll(AuthPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Cần đăng nhập.");
        }
        String now = nowIsoVn();
        authRepository.revokeAllUserRefreshTokens(principal.userId(), now, "LOGOUT_ALL");
        authRepository.incrementTokenVersion(principal.userId());
        recordAuthAudit(
                principal.merchantId(),
                principal.userId(),
                principal.displayName(),
                "AUTH_REVOKE_ALL",
                "Thu hồi toàn bộ phiên đăng nhập trên mọi thiết bị (" + principal.username() + ")",
                "REVOKED_ALL"
        );
    }

    public AuthUserDto getCurrentUser(AuthPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Chưa đăng nhập.");
        }
        return new AuthUserDto(
                principal.userId(),
                principal.username(),
                principal.displayName(),
                principal.merchantId(),
                principal.role()
        );
    }

    public boolean isAccessTokenActive(AuthPrincipal principal) {
        if (principal == null) {
            return false;
        }
        if (authRepository.isAccessTokenRevoked(principal.jti())) {
            return false;
        }
        return authRepository.findUserById(principal.userId())
                .filter(u -> "ACTIVE".equalsIgnoreCase(u.status()))
                .filter(u -> u.tokenVersion() == principal.tokenVersion())
                .isPresent();
    }

    private AuthSessionResult createNewFamilySession(AppUserRow user) {
        String now = nowIsoVn();
        String familyId = "FAM-" + shortUuid();
        String refreshId = "RTK-" + shortUuid();
        String rawRefresh = jwtTokenService.generateOpaqueRefreshToken();
        String refreshHash = jwtTokenService.sha256Hex(rawRefresh);
        String refreshExp = OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .plusSeconds(jwtTokenService.getRefreshTtlSeconds())
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        authRepository.insertRefreshToken(refreshId, familyId, user.userId(), refreshHash, refreshExp, now);

        var issuedAccess = jwtTokenService.issueAccessToken(
                user.userId(), user.username(), user.displayName(), user.merchantId(), user.role(), user.tokenVersion());
        return new AuthSessionResult(
                new AuthTokenResponseDto(
                        issuedAccess.token(),
                        "Bearer",
                        issuedAccess.expiresInSeconds(),
                        toUserDto(user)
                ),
                rawRefresh,
                jwtTokenService.getRefreshTtlSeconds()
        );
    }

    private void recordAuthAudit(
            String merchantId,
            String userId,
            String displayName,
            String eventType,
            String detail,
            String statusAfter) {
        String logId = "AUD-" + shortUuid();
        Map<String, Object> rawJson = new LinkedHashMap<>();
        rawJson.put("audit_id", logId);
        rawJson.put("merchant_id", merchantId);
        rawJson.put("user_id", userId);
        rawJson.put("action", eventType);
        rawJson.put("status_after", statusAfter);
        rawJson.put("account", PiiMasker.ACCOUNT_MASKED);

        appStateRepository.insertAuditLog(
                logId,
                merchantId,
                null,
                null,
                displayName,
                displayName,
                null,
                eventType,
                eventType,
                statusAfter,
                List.of(userId, merchantId),
                "Xác thực • " + displayName + " • " + merchantId,
                eventType,
                piiMasker.maskFreeText(detail),
                rawJson,
                nowIsoVn()
        );
    }

    private AuthUserDto toUserDto(AppUserRow row) {
        return new AuthUserDto(row.userId(), row.username(), row.displayName(), row.merchantId(), row.role());
    }

    private String clean(String v) {
        return v == null ? "" : v.strip().replaceAll("\\s+", " ");
    }

    private String shortUuid() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private String nowIsoVn() {
        return OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
