package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dabk.revenueassurance.config.TenantFilter;
import com.dabk.revenueassurance.security.PiiMasker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityGuardTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void overrideAppStateDb(DynamicPropertyRegistry registry) {
        registry.add("app.app-state-db-path", () -> tempDir.resolve("security-guard-app-state.sqlite").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantFilter tenantFilter;

    @Autowired
    @Qualifier("appJdbcClient")
    private JdbcClient appJdbc;

    @Test
    void enforcesTenantIsolation403AndBlocksPathTraversalObfuscation() throws Exception {
        // Cross-tenant order lookup: MCH-018 session trying to access ORD-00373 (MCH-011)
        MvcResult crossRes = mockMvc.perform(get("/api/merchants/MCH-018/orders/ORD-00373")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"))
                .andExpect(jsonPath("$.activeMerchantId").value("MCH-018"))
                .andReturn();
        String crossBody = crossRes.getResponse().getContentAsString();
        assertThat(crossBody).doesNotContain("MCH-011").doesNotContain("922807");

        // Cross-tenant audit-logs & consent -> 403
        mockMvc.perform(get("/api/merchants/MCH-011/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

        mockMvc.perform(post("/api/merchants/MCH-011/consent")
                        .header("X-Active-Merchant-Id", "MCH-018")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"granted":true,"explicitConfirmed":true,"consentedBy":"Attacker"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

        // Path traversal & obfuscation hardening -> 403 (never 500 or bypass)
        mockMvc.perform(get("/api/merchants/MCH-018/../MCH-011/dashboard")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

        for (String suspiciousUri : new String[]{
                "/api/merchants/MCH-018/../MCH-011/dashboard",
                "/api/merchants/MCH-018//dashboard",
                "/api/merchants/MCH-018;foo=bar/dashboard",
                "/api/merchants/MCH-018%2fMCH-011/dashboard",
                "/api/merchants/MCH-018%5cMCH-011/dashboard",
                "/api/merchants/MCH-018/%2e%2e/MCH-011/dashboard"
        }) {
            mockMvc.perform(get("/api/merchants/MCH-018/dashboard")
                            .with(req -> {
                                req.setRequestURI(suspiciousUri);
                                return req;
                            })
                            .header("X-Active-Merchant-Id", "MCH-018"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));
        }

        // Direct TenantFilter test for malformed percent-encoding (%ZZ, trailing %)
        for (String malformedUri : new String[]{
                "/api/merchants/MCH-%ZZ/dashboard",
                "/api/merchants/MCH-018%/dashboard"
        }) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", malformedUri);
            req.addHeader("X-Active-Merchant-Id", "MCH-018");
            MockHttpServletResponse res = new MockHttpServletResponse();
            tenantFilter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(403);
            assertThat(objectMapper.readTree(res.getContentAsString()).get("code").asText())
                    .isEqualTo("TENANT_ISOLATION_403");
        }
    }

    @Test
    void blocksPrefixEncodingAndNormalizationBypassInTenantFilter() throws Exception {
        // Prefix encoding & obfuscation bypasses BEFORE /api/merchants (PR #8 BLOCKER)
        for (String prefixBypassUri : new String[]{
                "/api/%6derchants/MCH-011/dashboard",
                "/api//merchants/MCH-011/dashboard",
                "/api;x=1/merchants/MCH-011/dashboard"
        }) {
            // Without X-Active-Merchant-Id header
            mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                            .with(req -> {
                                req.setRequestURI(prefixBypassUri);
                                return req;
                            }))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

            // Even with matching header, obfuscated URI MUST be blocked
            mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                            .with(req -> {
                                req.setRequestURI(prefixBypassUri);
                                return req;
                            })
                            .header("X-Active-Merchant-Id", "MCH-011"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));
        }

        // ServletPath normalization drift guard (servletPath decoded while requestURI obfuscated)
        MockHttpServletRequest decodedServletReq = new MockHttpServletRequest("GET", "/api/%6derchants/MCH-011/dashboard");
        decodedServletReq.setServletPath("/api/merchants/MCH-011/dashboard");
        MockHttpServletResponse decodedServletRes = new MockHttpServletResponse();
        tenantFilter.doFilter(decodedServletReq, decodedServletRes, new MockFilterChain());
        assertThat(decodedServletRes.getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(decodedServletRes.getContentAsString()).get("code").asText())
                .isEqualTo("TENANT_ISOLATION_403");
    }

    @Test
    void enforcesMakerChecker409AndInTransitLockAndMultiStepStateMachine() throws Exception {
        // EC-01: Approving IN_TRANSIT order (ORD-02186) MUST return 409 and NOT create approval_requests
        long beforeCount = appJdbc.sql("SELECT COUNT(*) FROM approval_requests WHERE order_id = 'ORD-02186'")
                .query(Long.class).single();
        mockMvc.perform(post("/api/merchants/MCH-018/orders/ORD-02186/approve")
                        .header("X-Active-Merchant-Id", "MCH-018")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("IN_TRANSIT_LOCKED_409"));
        long afterCount = appJdbc.sql("SELECT COUNT(*) FROM approval_requests WHERE order_id = 'ORD-02186'")
                .query(Long.class).single();
        assertThat(afterCount).isEqualTo(beforeCount);

        // Verify BLOCKED_409 audit for IN_TRANSIT records statusAfter=IN_TRANSIT (not PROPOSED)
        MvcResult inTransitAuditRes = mockMvc.perform(get("/api/merchants/MCH-018/audit-logs")
                        .param("status", "BLOCKED_409")
                        .param("q", "ORD-02186")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode inTransitLogs = objectMapper.readTree(inTransitAuditRes.getResponse().getContentAsString());
        assertThat(inTransitLogs.size()).isGreaterThanOrEqualTo(1);
        assertThat(inTransitLogs.get(0).get("statusAfter").asText()).isEqualTo("IN_TRANSIT");

        // 1-level approval (ORD-00047, 418.460 <= 1tr, changesBooks=false) -> APPROVED_SIMULATED
        mockMvc.perform(post("/api/merchants/MCH-018/orders/ORD-00047/approve")
                        .header("X-Active-Merchant-Id", "MCH-018")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A","note":"Nhắc J&T thanh toán; liên hệ 0912345678"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredLevels").value(1))
                .andExpect(jsonPath("$.status").value("APPROVED_SIMULATED"))
                .andExpect(jsonPath("$.note").value("Nhắc J&T thanh toán; liên hệ " + PiiMasker.PHONE_MASKED));

        // Repeat approveOrder on already APPROVED_SIMULATED order -> 409
        mockMvc.perform(post("/api/merchants/MCH-018/orders/ORD-00047/approve")
                        .header("X-Active-Merchant-Id", "MCH-018")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // Non-whitelisted actionType violating Propose-Only -> 400 Bad Request
        mockMvc.perform(post("/api/merchants/MCH-011/orders/ORD-00373/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A","approver2":"Trần Thị B","actionType":"EXECUTE_BANK_TRANSFER"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST_400"));

        // EC-02.1: Duplicate normalized approver names (including NFC vs NFD Unicode) -> 409 + BLOCKED_409
        mockMvc.perform(post("/api/merchants/MCH-011/orders/ORD-00373/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A","approver2":"  nguyễn   minh a "}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        mockMvc.perform(post("/api/merchants/MCH-011/orders/ORD-00373/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approver1\":\"Nguyễn Minh A\",\"approver2\":\"Nguyê\\u0303n Minh A\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // EC-02.2: Missing approver2 on ORD-00373 -> 409 + BLOCKED_409 audit log
        mockMvc.perform(post("/api/merchants/MCH-011/orders/ORD-00373/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Nguyễn Minh A"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // Verify BLOCKED_409 entries are persisted in GET /audit-logs (no rollback!)
        MvcResult mch11LogsRes = mockMvc.perform(get("/api/merchants/MCH-011/audit-logs")
                        .param("status", "BLOCKED_409")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode mch11Logs = objectMapper.readTree(mch11LogsRes.getResponse().getContentAsString());
        assertThat(mch11Logs.size()).isGreaterThanOrEqualTo(2);

        // EC-02.3: Household merchant HKD (MCH-002 / ORD-01386, 552đ, changesBooks=true) MUST enforce 2 levels
        mockMvc.perform(post("/api/merchants/MCH-002/orders/ORD-01386/approve")
                        .header("X-Active-Merchant-Id", "MCH-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Chủ hộ Cô Ba"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"))
                .andExpect(jsonPath("$.requiredLevels").value(2));

        mockMvc.perform(post("/api/merchants/MCH-002/orders/ORD-01386/approve")
                        .header("X-Active-Merchant-Id", "MCH-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":"Chủ hộ Cô Ba","approver2":"Kế toán dịch vụ D","note":"Cập nhật sổ phí MoMo 552đ"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requiredLevels").value(2))
                .andExpect(jsonPath("$.changesBooks").value(true))
                .andExpect(jsonPath("$.status").value("APPROVED_SIMULATED"));

        // Multi-step state machine: PROPOSED -> PENDING_SECOND_APPROVAL -> APPROVED_SIMULATED
        MvcResult createRes = mockMvc.perform(post("/api/merchants/MCH-011/approvals")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"ORD-00373","note":"Đề xuất hoàn tiền VNPAY"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.requiredLevels").value(2))
                .andReturn();
        String requestId = objectMapper.readTree(createRes.getResponse().getContentAsString())
                .get("requestId").asText();

        // Try skipping step 2 -> 409
        mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + requestId + "/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverName":"Nguyễn Minh A","skipSecondApproval":true}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // Step 1 -> PENDING_SECOND_APPROVAL
        mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + requestId + "/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverName":"Nguyễn Minh A"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_SECOND_APPROVAL"));

        // Step 2 with duplicate name -> 409
        mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + requestId + "/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverName":"nguyễn minh a"}
                                """))
                .andExpect(status().isConflict());

        // Step 2 with distinct approver -> APPROVED_SIMULATED
        mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + requestId + "/approve")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverName":"Trần Thị B"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED_SIMULATED"))
                .andExpect(jsonPath("$.approver1").value("Nguyễn Minh A"))
                .andExpect(jsonPath("$.approver2").value("Trần Thị B"));

        // Terminal state lock on rejectApproval after APPROVED_SIMULATED -> 409
        mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + requestId + "/reject")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverName":"Nguyễn Minh A","note":"Thử từ chối sau khi đã duyệt"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // HKD wording consistency on approvalDescription
        mockMvc.perform(get("/api/merchants/MCH-002/orders/ORD-01386")
                        .header("X-Active-Merchant-Id", "MCH-002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalDescription")
                        .value(org.hamcrest.Matchers.containsString("Chủ hộ & Đồng chủ hộ / Kế toán dịch vụ")));
    }

    @Test
    void enforcesConsentCheckpointAndVerifiedRevenueGateAndAuditImmutability() throws Exception {
        // Use MCH-015 for clean consent lifecycle test
        mockMvc.perform(get("/api/merchants/MCH-015/consent")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consentGranted").value(false));

        // Verified revenue MUST be locked (403 CONSENT_REQUIRED_403) before consent
        mockMvc.perform(get("/api/merchants/MCH-015/verified-revenue")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED_403"));

        // Explicit opt-in required (Luật 91/2025 & NĐ 356/2025)
        mockMvc.perform(post("/api/merchants/MCH-015/consent")
                        .header("X-Active-Merchant-Id", "MCH-015")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"granted":true,"explicitConfirmed":false,"consentedBy":"Nguyễn Văn C"}
                                """))
                .andExpect(status().isBadRequest());

        // Grant consent using consentGranted alias -> unlocks verified-revenue and logs CONSENT_GRANTED
        mockMvc.perform(post("/api/merchants/MCH-015/consent")
                        .header("X-Active-Merchant-Id", "MCH-015")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"consentGranted":true,"explicitConfirmed":true,"consentedBy":"Nguyễn Văn C"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consentGranted").value(true))
                .andExpect(jsonPath("$.status").value("CONSENT_GRANTED"));

        mockMvc.perform(get("/api/merchants/MCH-015/verified-revenue")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value("MCH-015"))
                .andExpect(jsonPath("$.piiMasked").value(true))
                .andExpect(jsonPath("$.accountMasked").value(PiiMasker.ACCOUNT_MASKED))
                .andExpect(jsonPath("$.verifiedSalesGmvVnd").isNumber())
                .andExpect(jsonPath("$.customerMoneyExposureVnd").isNumber())
                .andExpect(jsonPath("$.settledMatchRate").isNumber());

        // Revoke consent using granted -> re-locks verified-revenue and logs CONSENT_REVOKED
        mockMvc.perform(post("/api/merchants/MCH-015/consent")
                        .header("X-Active-Merchant-Id", "MCH-015")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"granted":false,"consentedBy":"Nguyễn Văn C"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consentGranted").value(false))
                .andExpect(jsonPath("$.status").value("CONSENT_REVOKED"));

        mockMvc.perform(get("/api/merchants/MCH-015/verified-revenue")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED_403"));

        // Verify audit_logs contains both CONSENT_GRANTED & CONSENT_REVOKED and 0% PII
        MvcResult logsRes = mockMvc.perform(get("/api/merchants/MCH-015/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isOk())
                .andReturn();
        String logsJson = logsRes.getResponse().getContentAsString();
        assertThat(logsJson).contains("CONSENT_GRANTED").contains("CONSENT_REVOKED");

        // No PUT / DELETE endpoints on audit-logs
        mockMvc.perform(put("/api/merchants/MCH-015/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/api/merchants/MCH-015/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-015"))
                .andExpect(status().isMethodNotAllowed());

        // DB trigger immutability check on latest log
        String latestLogId = objectMapper.readTree(logsJson).get(0).get("logId").asText();
        assertThatThrownBy(() -> appJdbc.sql("UPDATE audit_logs SET detail_masked = 'TAMPERED' WHERE log_id = ?")
                .param(latestLogId).update())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbc.sql("DELETE FROM audit_logs WHERE log_id = ?")
                .param(latestLogId).update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void audit12FormatsVietnameseAuditLabelsAndSystemGuardSummary() throws Exception {
        // 1. Trigger IN_TRANSIT BLOCKED_409 on ORD-02186 and verify no SYSTEM_GUARD leaks
        mockMvc.perform(post("/api/merchants/MCH-018/orders/ORD-02186/approve")
                        .header("X-Active-Merchant-Id", "MCH-018")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approver1":""}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IN_TRANSIT_LOCKED_409"));

        MvcResult mch18Audit = mockMvc.perform(get("/api/merchants/MCH-018/audit-logs")
                        .param("status", "BLOCKED_409")
                        .param("q", "ORD-02186")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode blockedNode = objectMapper.readTree(mch18Audit.getResponse().getContentAsString()).get(0);
        assertThat(blockedNode.get("statusLabel").asText()).isEqualTo("Bị chặn duyệt (409)");
        assertThat(blockedNode.get("approverSummary").asText()).isEqualTo("Hệ thống tự động chặn");
        assertThat(blockedNode.get("approverSummary").asText()).doesNotContain("SYSTEM_GUARD");

        // 2. Historical AUTH_* / RECON_DONE / unknown event records stored in audit_logs
        Map<String, String> expectedStatusLabels = Map.of(
                "AUTH_LOGIN", "Đăng nhập hệ thống",
                "AUTH_LOGOUT_REVOKED", "Đăng xuất (Thu hồi phiên)",
                "AUTH_REGISTERED", "Đăng ký tài khoản",
                "AUTH_REFRESH_REUSE_REVOKED", "Cảnh báo dùng lại phiên (Đã khóa)",
                "AUTH_REVOKE_ALL", "Đăng xuất tất cả thiết bị",
                "RECON_DONE", "Hoàn tất đối soát",
                "CUSTOM_UNKNOWN_EVENT", "Sự kiện hệ thống"
        );
        int idx = 1;
        for (String eventType : expectedStatusLabels.keySet()) {
            appJdbc.sql("""
                    INSERT INTO audit_logs (
                        log_id, merchant_id, request_id, order_id, actor, event_type,
                        source_records_json, detail_masked, created_at,
                        actor_1, actor_2, action, status_after, evidence_summary, control_note, raw_json
                    ) VALUES (?, ?, NULL, NULL, ?, ?, '[]', ?, ?, NULL, NULL, ?, ?, ?, ?, '{}')
                    """)
                    .params(
                            "AUD-TEST12-" + idx,
                            "MCH-012",
                            "CUSTOM_UNKNOWN_EVENT".equals(eventType) ? "SYSTEM_GUARD" : "user@example.com",
                            eventType,
                            eventType,
                            "2026-12-22T10:00:0" + idx + "+07:00",
                            eventType,
                            eventType,
                            "Sự kiện kiểm thử " + eventType,
                            eventType
                    )
                    .update();
            idx++;
        }

        MvcResult mch12LogsRes = mockMvc.perform(get("/api/merchants/MCH-012/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-012"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode mch12Logs = objectMapper.readTree(mch12LogsRes.getResponse().getContentAsString());
        assertThat(mch12Logs.size()).isGreaterThanOrEqualTo(expectedStatusLabels.size());

        Pattern upperSnakePattern = Pattern.compile("^[A-Z][A-Z0-9_]{2,}$");
        for (JsonNode row : mch12Logs) {
            String status = row.get("status").asText();
            String statusLabel = row.get("statusLabel").asText();
            String controlNote = row.get("controlNote").asText();
            String approverSummary = row.get("approverSummary").asText();

            if (expectedStatusLabels.containsKey(status)) {
                assertThat(statusLabel).isEqualTo(expectedStatusLabels.get(status));
            }
            assertThat(upperSnakePattern.matcher(statusLabel).matches()).isFalse();
            assertThat(upperSnakePattern.matcher(controlNote).matches()).isFalse();
            assertThat(approverSummary).doesNotContain("SYSTEM_GUARD");
            if ("CUSTOM_UNKNOWN_EVENT".equals(status)) {
                assertThat(approverSummary).isEqualTo("Hệ thống tự động chặn");
                assertThat(controlNote).isEqualTo("Kiểm soát hệ thống");
            }
        }
    }
}
