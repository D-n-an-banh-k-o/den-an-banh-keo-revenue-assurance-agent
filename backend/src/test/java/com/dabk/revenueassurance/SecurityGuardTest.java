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
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.security.PiiMasker;
import com.dabk.revenueassurance.service.AiProxyService;
import com.dabk.revenueassurance.service.ConsentService;
import com.dabk.revenueassurance.service.MerchantKpiService;
import com.dabk.revenueassurance.service.OrderEvidenceService;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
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

    @Autowired
    @Qualifier("sourceJdbcClient")
    private JdbcClient sourceJdbc;

    @Autowired
    private OrderEvidenceService orderEvidenceService;

    @Autowired
    private MerchantKpiService merchantKpiService;

    @Autowired
    private ConsentService consentService;

    @Autowired
    private ReconciliationSnapshotService snapshotService;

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

        // 3. Non-blocked SYSTEM/empty-actor events (RECON_DONE / PROPOSED) MUST NOT be falsified as "Hệ thống tự động chặn"
        appJdbc.sql("""
                INSERT INTO audit_logs (
                    log_id, merchant_id, request_id, order_id, actor, event_type,
                    source_records_json, detail_masked, created_at,
                    actor_1, actor_2, action, status_after, evidence_summary, control_note, raw_json
                ) VALUES ('AUD-SYS-RECON', 'MCH-012', NULL, NULL, 'SYSTEM', 'RECON_DONE', '[]', 'RECON_DONE',
                          '2026-12-22T10:05:00+07:00', NULL, NULL, 'RECON_DONE', 'RECON_DONE', 'Đối soát định kỳ', 'RECON_DONE', '{}'),
                         ('AUD-SYS-PROP', 'MCH-012', NULL, NULL, '', 'PROPOSED', '[]', 'PROPOSED',
                          '2026-12-22T10:05:01+07:00', NULL, NULL, 'PROPOSE', 'PROPOSED', 'Tạo đề xuất', 'Đề xuất chờ duyệt', '{}')
                """).update();
        MvcResult nonBlockedRes = mockMvc.perform(get("/api/merchants/MCH-012/audit-logs")
                        .header("X-Active-Merchant-Id", "MCH-012"))
                .andExpect(status().isOk())
                .andReturn();
        for (JsonNode row : objectMapper.readTree(nonBlockedRes.getResponse().getContentAsString())) {
            if ("AUD-SYS-RECON".equals(row.get("logId").asText())) {
                assertThat(row.get("approverSummary").asText()).isEqualTo("Hệ thống");
            }
            if ("AUD-SYS-PROP".equals(row.get("logId").asText())) {
                assertThat(row.get("approverSummary").asText()).isEqualTo("Chưa có người duyệt");
            }
        }
    }

    @Test
    void audit01LocksDiscoveryRawPiiAndEnforcesConsentNetRevenueAndErrorContracts() throws Exception {
        // 1. Raw discovery endpoints MUST be removed (404 Not Found)
        mockMvc.perform(get("/api/discovery/fixed-orders"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/discovery/merchants"))
                .andExpect(status().isNotFound());

        // Public endpoints (/api/discovery/summary & /v3/api-docs) MUST expose 0 raw PII
        String summaryBody = mockMvc.perform(get("/api/discovery/summary"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String apiDocsBody = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.version").value("v1.0.0"))
                .andReturn().getResponse().getContentAsString();

        Pattern rawVnPhonePattern = Pattern.compile("(?<!\\d)(?:\\+84|0)(?:3|5|7|8|9)[0-9*xX\\-]{6,10}(?!\\d)");
        Pattern rawEmailPattern = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
        assertThat(rawVnPhonePattern.matcher(summaryBody).find()).isFalse();
        assertThat(rawEmailPattern.matcher(summaryBody).find()).isFalse();

        List<String> rawPiiSamples = new java.util.ArrayList<>();
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT customer_name FROM sales_orders WHERE TRIM(customer_name) != '' LIMIT 100")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT bank_account_no FROM merchants WHERE TRIM(bank_account_no) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT contact_email FROM merchants WHERE TRIM(contact_email) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT address FROM merchants WHERE TRIM(address) != ''")
                .query(String.class).list());
        for (String pii : rawPiiSamples) {
            if (pii != null && pii.length() >= 5) {
                assertThat(summaryBody).doesNotContain(pii);
                assertThat(apiDocsBody).doesNotContain(pii);
            }
        }

        // 2. Consent Gate on /channel-recommendation + Net Verified Revenue on MCH-011
        mockMvc.perform(get("/api/merchants/MCH-018/channel-recommendation")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verifiedRevenueVnd").value(org.hamcrest.Matchers.nullValue()));

        mockMvc.perform(post("/api/merchants/MCH-011/consent")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"granted":true,"explicitConfirmed":true,"consentedBy":"Nguyễn Thị Kiểm Toán"}
                                """))
                .andExpect(status().isOk());
        try {
            mockMvc.perform(get("/api/merchants/MCH-011/verified-revenue")
                            .header("X-Active-Merchant-Id", "MCH-011"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.verifiedSalesBankInflowVnd").value(46656219))
                    .andExpect(jsonPath("$.customerMoneyExposureVnd").value(-1720047))
                    .andExpect(jsonPath("$.netVerifiedRevenueVnd").value(44936172));

            MvcResult mch11ChRes = mockMvc.perform(get("/api/merchants/MCH-011/channel-recommendation")
                            .header("X-Active-Merchant-Id", "MCH-011"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.verifiedRevenueVnd").value(44936172))
                    .andReturn();
            assertThat(mch11ChRes.getResponse().getContentAsString()).doesNotContain("sao kê. gồm");
        } finally {
            mockMvc.perform(post("/api/merchants/MCH-011/consent")
                            .header("X-Active-Merchant-Id", "MCH-011")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"granted":false,"consentedBy":"Nguyễn Thị Kiểm Toán"}
                                    """))
                    .andExpect(status().isOk());
        }

        // 3. Error contracts: NOT_FOUND_404, BAD_REQUEST_400 on malformed JSON, and active proposal 409 conflict
        mockMvc.perform(get("/api/merchants/MCH-999/dashboard")
                        .header("X-Active-Merchant-Id", "MCH-999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND_404"));

        mockMvc.perform(post("/api/merchants/MCH-011/consent")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST_400"));

        // Pick a fresh MCH-011 exception order (not ORD-00373) to test active-proposal 409 guard independently
        String secondMch11OrderId = snapshotService.getSnapshot().casesByMerchantId().get("MCH-011").stream()
                .filter(c -> c.isException() && !"ORD-00373".equals(c.orderId()))
                .map(ReconciliationCaseResult::orderId)
                .findFirst()
                .orElseThrow();
        MvcResult firstProp = mockMvc.perform(post("/api/merchants/MCH-011/approvals")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + secondMch11OrderId + "\",\"note\":\"Khởi tạo lần 1\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String firstReqId = objectMapper.readTree(firstProp.getResponse().getContentAsString()).get("requestId").asText();

        mockMvc.perform(post("/api/merchants/MCH-011/approvals")
                        .header("X-Active-Merchant-Id", "MCH-011")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + secondMch11OrderId + "\",\"note\":\"Tạo trùng PROPOSED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));

        // Clean up by rejecting if needed or test PENDING_SECOND_APPROVAL if 2-level
        int reqLevels = objectMapper.readTree(firstProp.getResponse().getContentAsString()).get("requiredLevels").asInt();
        if (reqLevels == 2) {
            mockMvc.perform(post("/api/merchants/MCH-011/approvals/" + firstReqId + "/approve")
                            .header("X-Active-Merchant-Id", "MCH-011")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"approverName":"Kế toán X"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PENDING_SECOND_APPROVAL"));
            mockMvc.perform(post("/api/merchants/MCH-011/approvals")
                            .header("X-Active-Merchant-Id", "MCH-011")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"orderId\":\"" + secondMch11OrderId + "\",\"note\":\"Tạo trùng PENDING_2\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("MAKER_CHECKER_CONFLICT_409"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void audit01ForwardsAiDynamicContextRespectsGuardrailBlockAndFixesFallback() throws Exception {
        AtomicReference<String> explainMerchantHeader = new AtomicReference<>();
        AtomicReference<JsonNode> explainBodyRef = new AtomicReference<>();
        AtomicReference<JsonNode> adviceBodyRef = new AtomicReference<>();

        HttpServer mockAi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockAi.createContext("/internal/explain", exchange -> {
            explainMerchantHeader.set(exchange.getRequestHeaders().getFirst("X-Active-Merchant-Id"));
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            explainBodyRef.set(objectMapper.readTree(new String(reqBytes, StandardCharsets.UTF_8)));
            byte[] resp = """
                    {"orderId":"ORD-00047","merchantId":"MCH-018","viewMode":"accountant","rootCauseCode":"COD_NOT_REMITTED","priorityTier":"P2","openExposureVnd":418460,"isInTransit":false,"approvalRequiredLevels":1,"changesBooks":false,"proposalStatus":"PROPOSED","causeVi":"ok","proposalVi":"ok","draftText":"ok","evidenceRefs":["ORD-00047"],"requiredAttachments":["Bien ban ban giao COD"],"modelUsed":"mock-ai","cached":false,"fallbackUsed":false,"latencyMs":1.0}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockAi.createContext("/internal/channel-advice", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            JsonNode reqJson = objectMapper.readTree(new String(reqBytes, StandardCharsets.UTF_8));
            adviceBodyRef.set(reqJson);
            boolean block = reqJson.path("userPrompt").asText("").contains("BLOCK_TEST");
            String body = block
                    ? """
                      {"guardrailBlocked":true,"guardrailCode":"G3A","guardrailMessageVi":"Chặn out-of-scope","executiveSummaryVi":"Bị chặn bởi Guardrail","vpbankAlternatives":[],"modelUsed":"mock-ai","cached":false,"fallbackUsed":false,"latencyMs":1.0}
                      """
                    : """
                      {"guardrailBlocked":false,"executiveSummaryVi":"Đề xuất chuyển MerchantQR","vpbankAlternatives":[{"productId":"MerchantQR","productName":"VPBank MerchantQR","fitForMerchant":true,"publicFee20260801":"0,3%","assumptionNotes":"Sandbox assumption","comparisonVi":"Phù hợp hơn","whatWouldMakeVpbankBetterVi":"Giảm phí đối soát & tích hợp API tự động"}],"modelUsed":"mock-ai","cached":false,"fallbackUsed":false,"latencyMs":1.0}
                      """;
            byte[] resp = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockAi.start();
        try {
            AiProxyService liveProxy = new AiProxyService(
                    orderEvidenceService,
                    merchantKpiService,
                    consentService,
                    "http://127.0.0.1:" + mockAi.getAddress().getPort());

            Map<String, Object> explainResp = liveProxy.explainOrder("MCH-018", "ORD-00047", "accountant");
            assertThat(explainMerchantHeader.get()).isEqualTo("MCH-018");
            assertThat(explainBodyRef.get().has("overdueDays")).isTrue();
            assertThat(explainBodyRef.get().get("overdueDays").asInt()).isGreaterThan(0);
            assertThat(explainBodyRef.get().has("feeBookedVnd")).isTrue();
            assertThat(explainBodyRef.get().has("contractualFeeVnd")).isTrue();
            assertThat(explainBodyRef.get().has("feeDiffVnd")).isTrue();
            assertThat(explainBodyRef.get().has("grossRefundVnd")).isTrue();
            assertThat(explainBodyRef.get().get("opsTickets").isArray()).isTrue();
            assertThat((List<?>) explainResp.get("requiredAttachments")).isNotEmpty();

            // Non-blocked advice forwards whatWouldMakeVpbankBetterVi + sends dynamic KPI context
            Map<String, Object> okAdvice = liveProxy.getChannelRecommendation("MCH-018", "Tư vấn kênh");
            assertThat(adviceBodyRef.get().get("providerBreakdown").isArray()).isTrue();
            assertThat(adviceBodyRef.get().get("providerBreakdown").size()).isGreaterThan(0);
            assertThat(adviceBodyRef.get().get("topRootCauses").isArray()).isTrue();
            assertThat(adviceBodyRef.get().get("inTransitOrderIds").isArray()).isTrue();
            List<Map<String, Object>> products = (List<Map<String, Object>>) okAdvice.get("vpbankProducts");
            assertThat(products).hasSize(1);
            assertThat(products.getFirst().get("whatWouldMakeVpbankBetterVi"))
                    .isEqualTo("Giảm phí đối soát & tích hợp API tự động");

            // Guardrail-blocked advice MUST NOT inject 4 fallback vpbankProducts cards
            Map<String, Object> blockedAdvice = liveProxy.getChannelRecommendation("MCH-018", "BLOCK_TEST");
            assertThat(blockedAdvice.get("guardrailBlocked")).isEqualTo(true);
            assertThat((List<?>) blockedAdvice.get("vpbankProducts")).isEmpty();
        } finally {
            mockAi.stop(0);
        }

        // Offline fallback check on a NONE order -> proposalStatus=NO_ACTION & full evidenceRefs
        AiProxyService offlineProxy = new AiProxyService(
                orderEvidenceService,
                merchantKpiService,
                consentService,
                "http://127.0.0.1:1");
        String noneOrderId = snapshotService.getSnapshot().casesByMerchantId().get("MCH-011").stream()
                .filter(c -> c.rootCauseCode() == RootCauseCode.NONE && !c.paymentIds().isEmpty())
                .map(ReconciliationCaseResult::orderId)
                .findFirst()
                .orElseThrow();
        Map<String, Object> noneFallback = offlineProxy.explainOrder("MCH-011", noneOrderId, "accountant");
        assertThat(noneFallback.get("fallbackUsed")).isEqualTo(true);
        assertThat(noneFallback.get("proposalStatus")).isEqualTo("NO_ACTION");
        assertThat((List<?>) noneFallback.get("evidenceRefs")).hasSizeGreaterThan(1);
    }
}
