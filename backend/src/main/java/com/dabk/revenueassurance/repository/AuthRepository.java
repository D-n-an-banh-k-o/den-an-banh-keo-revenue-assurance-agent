package com.dabk.revenueassurance.repository;

import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Operational Auth repository on app_state.sqlite (app_users, refresh_tokens, revoked_access_tokens).
 * Never touches revenue_assurance.sqlite (mode=ro).
 */
@Repository
public class AuthRepository {

    public record AppUserRow(
            String userId,
            String username,
            String passwordHash,
            String displayName,
            String merchantId,
            String role,
            int tokenVersion,
            String status,
            String createdAt
    ) {
    }

    public record RefreshTokenRow(
            String tokenId,
            String familyId,
            String userId,
            String tokenHash,
            String expiresAt,
            String usedAt,
            String replacedById,
            String revokedAt,
            String revokedReason,
            String createdAt
    ) {
    }

    private final JdbcClient appJdbc;

    public AuthRepository(@Qualifier("appJdbcClient") JdbcClient appJdbc) {
        this.appJdbc = appJdbc;
    }

    public Optional<AppUserRow> findUserByUsername(String username) {
        String sql = """
                SELECT user_id, username, password_hash, display_name, merchant_id,
                       role, token_version, status, created_at
                  FROM app_users
                 WHERE LOWER(username) = LOWER(?)
                """;
        return appJdbc.sql(sql).param(username).query((rs, rowNum) -> mapUser(rs)).optional();
    }

    public Optional<AppUserRow> findUserById(String userId) {
        String sql = """
                SELECT user_id, username, password_hash, display_name, merchant_id,
                       role, token_version, status, created_at
                  FROM app_users
                 WHERE user_id = ?
                """;
        return appJdbc.sql(sql).param(userId).query((rs, rowNum) -> mapUser(rs)).optional();
    }

    public boolean existsByUsername(String username) {
        Long cnt = appJdbc.sql("SELECT COUNT(*) FROM app_users WHERE LOWER(username) = LOWER(?)")
                .param(username)
                .query(Long.class)
                .single();
        return cnt != null && cnt > 0;
    }

    public void insertUser(
            String userId,
            String username,
            String passwordHash,
            String displayName,
            String merchantId,
            String role,
            String createdAt) {
        String sql = """
                INSERT INTO app_users (
                    user_id, username, password_hash, display_name, merchant_id,
                    role, token_version, status, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)
                """;
        appJdbc.sql(sql)
                .params(userId, username, passwordHash, displayName, merchantId, role, createdAt)
                .update();
    }

    public void incrementTokenVersion(String userId) {
        appJdbc.sql("UPDATE app_users SET token_version = token_version + 1 WHERE user_id = ?")
                .param(userId)
                .update();
    }

    public void insertRefreshToken(
            String tokenId,
            String familyId,
            String userId,
            String tokenHash,
            String expiresAt,
            String createdAt) {
        String sql = """
                INSERT INTO refresh_tokens (
                    token_id, family_id, user_id, token_hash, expires_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        appJdbc.sql(sql)
                .params(tokenId, familyId, userId, tokenHash, expiresAt, createdAt)
                .update();
    }

    public Optional<RefreshTokenRow> findRefreshTokenByHash(String tokenHash) {
        String sql = """
                SELECT token_id, family_id, user_id, token_hash, expires_at,
                       used_at, replaced_by_id, revoked_at, revoked_reason, created_at
                  FROM refresh_tokens
                 WHERE token_hash = ?
                """;
        return appJdbc.sql(sql).param(tokenHash).query((rs, rowNum) -> mapRefreshToken(rs)).optional();
    }

    public int markRefreshTokenUsed(String tokenId, String usedAt, String replacedById) {
        String sql = """
                UPDATE refresh_tokens
                   SET used_at = ?, replaced_by_id = ?
                 WHERE token_id = ? AND used_at IS NULL AND revoked_at IS NULL
                """;
        return appJdbc.sql(sql).params(usedAt, replacedById, tokenId).update();
    }

    public int revokeFamily(String familyId, String revokedAt, String reason) {
        String sql = """
                UPDATE refresh_tokens
                   SET revoked_at = COALESCE(revoked_at, ?),
                       revoked_reason = COALESCE(revoked_reason, ?)
                 WHERE family_id = ? AND revoked_at IS NULL
                """;
        return appJdbc.sql(sql).params(revokedAt, reason, familyId).update();
    }

    public int revokeAllUserRefreshTokens(String userId, String revokedAt, String reason) {
        String sql = """
                UPDATE refresh_tokens
                   SET revoked_at = COALESCE(revoked_at, ?),
                       revoked_reason = COALESCE(revoked_reason, ?)
                 WHERE user_id = ? AND revoked_at IS NULL
                """;
        return appJdbc.sql(sql).params(revokedAt, reason, userId).update();
    }

    public void insertRevokedAccessToken(String jti, String userId, String expiresAt, String revokedAt) {
        String sql = """
                INSERT OR IGNORE INTO revoked_access_tokens (
                    jti, user_id, expires_at, revoked_at
                ) VALUES (?, ?, ?, ?)
                """;
        appJdbc.sql(sql).params(jti, userId, expiresAt, revokedAt).update();
    }

    public boolean isAccessTokenRevoked(String jti) {
        Long cnt = appJdbc.sql("SELECT COUNT(*) FROM revoked_access_tokens WHERE jti = ?")
                .param(jti)
                .query(Long.class)
                .single();
        return cnt != null && cnt > 0;
    }

    private AppUserRow mapUser(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AppUserRow(
                rs.getString("user_id"),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getString("display_name"),
                rs.getString("merchant_id"),
                rs.getString("role"),
                rs.getInt("token_version"),
                rs.getString("status"),
                rs.getString("created_at")
        );
    }

    private RefreshTokenRow mapRefreshToken(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RefreshTokenRow(
                rs.getString("token_id"),
                rs.getString("family_id"),
                rs.getString("user_id"),
                rs.getString("token_hash"),
                rs.getString("expires_at"),
                rs.getString("used_at"),
                rs.getString("replaced_by_id"),
                rs.getString("revoked_at"),
                rs.getString("revoked_reason"),
                rs.getString("created_at")
        );
    }
}
