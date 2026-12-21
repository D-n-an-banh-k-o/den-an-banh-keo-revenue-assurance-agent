package com.dabk.revenueassurance.security;

import com.dabk.revenueassurance.domain.exception.UnauthorizedException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies compact HS256 JWT Access Tokens and cryptographic Refresh Tokens.
 */
@Service
public class JwtTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final Base64.Encoder B64_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DEC = Base64.getUrlDecoder();

    private final byte[] secretBytes;
    private final long accessTtlSeconds;
    private final long refreshTtlSeconds;
    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom = new SecureRandom();

    public JwtTokenService(
            @Value("${app.auth.jwt-secret}") String secret,
            @Value("${app.auth.access-ttl-seconds:900}") long accessTtlSeconds,
            @Value("${app.auth.refresh-ttl-seconds:604800}") long refreshTtlSeconds,
            ObjectMapper objectMapper) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("app.auth.jwt-secret must be at least 32 bytes.");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.accessTtlSeconds = accessTtlSeconds;
        this.refreshTtlSeconds = refreshTtlSeconds;
        this.objectMapper = objectMapper;
    }

    public record IssuedAccessToken(
            String token,
            String jti,
            long expiresInSeconds,
            Instant expiresAt
    ) {
    }

    public IssuedAccessToken issueAccessToken(
            String userId,
            String username,
            String displayName,
            String merchantId,
            String role,
            int tokenVersion) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTtlSeconds);
        String jti = "JWT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(Locale.ROOT);

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", userId);
        claims.put("username", username);
        claims.put("displayName", displayName);
        claims.put("merchantId", merchantId);
        claims.put("role", role);
        claims.put("ver", tokenVersion);
        claims.put("jti", jti);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", exp.getEpochSecond());

        try {
            String headerB64 = B64_ENC.encodeToString(objectMapper.writeValueAsBytes(header));
            String payloadB64 = B64_ENC.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = B64_ENC.encodeToString(hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8)));
            return new IssuedAccessToken(signingInput + "." + sigB64, jti, accessTtlSeconds, exp);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign JWT", ex);
        }
    }

    public AuthPrincipal verifyAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Thiếu Access Token.");
        }
        String[] parts = token.strip().split("\\.");
        if (parts.length != 3) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Access Token sai định dạng.");
        }
        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSig = hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8));
        byte[] actualSig;
        try {
            actualSig = B64_DEC.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Chữ ký JWT không hợp lệ.");
        }
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Chữ ký JWT không hợp lệ.");
        }

        Map<String, Object> header;
        Map<String, Object> claims;
        try {
            header = objectMapper.readValue(B64_DEC.decode(parts[0]), MAP_TYPE);
            claims = objectMapper.readValue(B64_DEC.decode(parts[1]), MAP_TYPE);
        } catch (Exception ex) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Payload JWT không hợp lệ.");
        }

        if (!"HS256".equals(header.get("alg"))) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Thuật toán JWT không được hỗ trợ.");
        }

        long expEpoch = toLong(claims.get("exp"));
        if (Instant.now().getEpochSecond() >= expEpoch) {
            throw new UnauthorizedException("AUTH_TOKEN_EXPIRED_401", "401 Unauthorized: Access Token đã hết hạn.");
        }

        String userId = strClaim(claims, "sub");
        String username = strClaim(claims, "username");
        String displayName = strClaim(claims, "displayName");
        String merchantId = strClaim(claims, "merchantId");
        String role = strClaim(claims, "role");
        String jti = strClaim(claims, "jti");
        int tokenVersion = (int) toLong(claims.get("ver"));
        if (userId.isEmpty() || username.isEmpty() || merchantId.isEmpty() || role.isEmpty() || jti.isEmpty()) {
            throw new UnauthorizedException("UNAUTHORIZED_401", "401 Unauthorized: Thiếu claims bắt buộc trong JWT.");
        }
        return new AuthPrincipal(userId, username, displayName, merchantId, role, tokenVersion, jti);
    }

    public Instant extractExpiresAtUnchecked(String token) {
        try {
            String[] parts = token.strip().split("\\.");
            if (parts.length != 3) {
                return Instant.now().plusSeconds(accessTtlSeconds);
            }
            Map<String, Object> claims = objectMapper.readValue(B64_DEC.decode(parts[1]), MAP_TYPE);
            return Instant.ofEpochSecond(toLong(claims.get("exp")));
        } catch (Exception ex) {
            return Instant.now().plusSeconds(accessTtlSeconds);
        }
    }

    public String generateOpaqueRefreshToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return B64_ENC.encodeToString(bytes);
    }

    public String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                sb.append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
    }

    public long getRefreshTtlSeconds() {
        return refreshTtlSeconds;
    }

    private byte[] hmacSha256(byte[] input) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            return mac.doFinal(input);
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 error", ex);
        }
    }

    private String strClaim(Map<String, Object> claims, String key) {
        Object val = claims.get(key);
        return val == null ? "" : String.valueOf(val).strip();
    }

    private long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        return val == null ? 0L : Long.parseLong(String.valueOf(val));
    }
}
