package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = "app.auth.require-jwt=true")
@AutoConfigureMockMvc
class AuthJwtRotationTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void overrideAppStateDb(DynamicPropertyRegistry registry) {
        registry.add("app.app-state-db-path", () -> tempDir.resolve("auth-jwt-app-state.sqlite").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier("appJdbcClient")
    private JdbcClient appJdbc;

    @Test
    void enforcesStrictJwt401AndPreAuthorizeRoleAndTenantChecks() throws Exception {
        // Missing token -> 401 UNAUTHORIZED_401 (even if X-Active-Merchant-Id is forged!)
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED_401"));

        // Invalid signature JWT -> 401
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("Authorization", "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized());

        // Bad inviteCode on register -> 400
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"rogue_user","password":"Password123","displayName":"Rogue","merchantId":"MCH-018","role":"OWNER","inviteCode":"WRONG"}
                                """))
                .andExpect(status().isBadRequest());

        // Valid register with inviteCode DABK-MCH-018 -> 201 Created + HttpOnly refresh cookie
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"gocbep_staff","password":"Password123","displayName":"Nhân viên Góc Bếp","merchantId":"MCH-018","role":"ACCOUNTANT","inviteCode":"DABK-MCH-018"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.merchantId").value("MCH-018"))
                .andExpect(jsonPath("$.user.role").value("ACCOUNTANT"))
                .andReturn();
        String accToken = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("accessToken").asText();
        assertThat(regRes.getResponse().getCookie("dabk_refresh_token")).isNotNull();

        // Duplicate username -> 409
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"gocbep_staff","password":"Password123","displayName":"Dup","merchantId":"MCH-018","role":"ACCOUNTANT","inviteCode":"DABK-MCH-018"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_EXISTS_409"));

        // ACCOUNTANT can read MCH-018 dashboard WITHOUT needing X-Active-Merchant-Id header
        mockMvc.perform(get("/api/merchants/MCH-018/dashboard")
                        .header("Authorization", "Bearer " + accToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchant.merchantId").value("MCH-018"));

        // Cross-tenant call with valid MCH-018 JWT to MCH-011 -> @PreAuthorize returns 403 TENANT_ISOLATION_403
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("Authorization", "Bearer " + accToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

        // Role RBAC: ACCOUNTANT cannot POST /consent (@PreAuthorize hasRole('OWNER')) -> 403 ROLE_FORBIDDEN_403
        mockMvc.perform(post("/api/merchants/MCH-018/consent")
                        .header("Authorization", "Bearer " + accToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"consentGranted":true,"explicitConfirmed":true,"consentedBy":"Staff"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ROLE_FORBIDDEN_403"));

        // Login as seeded OWNER (mch018_owner) -> POST /consent succeeds (200)
        MvcResult ownerLogin = login("mch018_owner", "DabkDemo@2026");
        String ownerToken = extractAccess(ownerLogin);
        mockMvc.perform(post("/api/merchants/MCH-018/consent")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"consentGranted":true,"explicitConfirmed":true,"consentedBy":"Chủ shop Góc Bếp"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONSENT_GRANTED"));

        // Role RBAC: CHECKER cannot GET /verified-revenue -> 403 ROLE_FORBIDDEN_403
        String checkerToken = extractAccess(login("mch011_checker", "DabkDemo@2026"));
        mockMvc.perform(get("/api/merchants/MCH-011/verified-revenue")
                        .header("Authorization", "Bearer " + checkerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ROLE_FORBIDDEN_403"));
    }

    @Test
    void enforcesRefreshTokenRotationAndRevokesFamilyOnReuseAttack() throws Exception {
        MvcResult loginRes = login("mch011_maker", "DabkDemo@2026");
        String access1 = extractAccess(loginRes);
        Cookie refresh1 = loginRes.getResponse().getCookie("dabk_refresh_token");
        assertThat(refresh1).isNotNull();

        // 1st valid rotation -> issues access2 + refresh2
        MvcResult refreshRes = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(refresh1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("mch011_maker"))
                .andReturn();
        String access2 = extractAccess(refreshRes);
        Cookie refresh2 = refreshRes.getResponse().getCookie("dabk_refresh_token");
        assertThat(refresh2).isNotNull();
        assertThat(refresh2.getValue()).isNotEqualTo(refresh1.getValue());

        // access1 still valid briefly until token_version bumps (before reuse), and access2 works
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + access2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value("MCH-011"));

        // REUSE ATTACK: attacker replays refresh1 -> 401 AUTH_TOKEN_REUSED_401
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(refresh1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REUSED_401"));

        // Child refresh2 in same family MUST now be revoked too!
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(refresh2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED_401"));

        // Active Access JWT access2 MUST also be invalidated immediately because token_version incremented!
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("Authorization", "Bearer " + access2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED_401"));
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("Authorization", "Bearer " + access1))
                .andExpect(status().isUnauthorized());

        // Audit log persisted AUTH_REFRESH_REUSE_REVOKED despite 401!
        Long reuseAuditCount = appJdbc.sql(
                        "SELECT COUNT(*) FROM audit_logs WHERE merchant_id = 'MCH-011' AND event_type = 'AUTH_REFRESH_REUSE_REVOKED'")
                .query(Long.class).single();
        assertThat(reuseAuditCount).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void enforcesImmediateRevocationOnLogoutAndLogoutAll() throws Exception {
        MvcResult loginRes = login("mch002_owner", "DabkDemo@2026");
        String accessToken = extractAccess(loginRes);
        Cookie refreshCookie = loginRes.getResponse().getCookie("dabk_refresh_token");

        // Logout -> immediately revokes current Access JWT jti + Refresh family
        mockMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer " + accessToken)
                        .cookie(refreshCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOGGED_OUT_REVOKED"));

        mockMvc.perform(get("/api/merchants/MCH-002/dashboard")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED_401"));

        mockMvc.perform(post("/api/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isUnauthorized());

        // Two concurrent sessions -> logout-all kills BOTH!
        MvcResult s1 = login("mch002_owner", "DabkDemo@2026");
        MvcResult s2 = login("mch002_owner", "DabkDemo@2026");
        String a1 = extractAccess(s1);
        String a2 = extractAccess(s2);
        Cookie r2 = s2.getResponse().getCookie("dabk_refresh_token");

        mockMvc.perform(post("/api/auth/logout-all")
                        .header("Authorization", "Bearer " + a1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ALL_SESSIONS_REVOKED"));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + a2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED_401"));
        mockMvc.perform(post("/api/auth/refresh").cookie(r2))
                .andExpect(status().isUnauthorized());
    }

    private MvcResult login(String username, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
    }

    private String extractAccess(MvcResult res) throws Exception {
        JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
        return node.get("accessToken").asText();
    }
}
