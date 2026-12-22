package com.dabk.revenueassurance.repository;

import com.dabk.revenueassurance.domain.dto.ApprovalActionResponseDto;
import com.dabk.revenueassurance.domain.dto.AuditLogEntryDto;
import com.dabk.revenueassurance.domain.dto.ConsentStatusResponseDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Operational Read/Write repository for app_state.sqlite only (never touches source DB).
 * audit_logs is strictly INSERT-only (no UPDATE or DELETE methods; enforced by SQLite triggers).
 */
@Repository
public class AppStateRepository {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final Pattern UPPER_SNAKE_CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{2,}$");
    private static final String SYSTEM_AUTO_BLOCK_LABEL = "Hệ thống tự động chặn";

    private final JdbcClient appJdbc;
    private final ObjectMapper objectMapper;

    public AppStateRepository(
            @Qualifier("appJdbcClient") JdbcClient appJdbc,
            ObjectMapper objectMapper) {
        this.appJdbc = appJdbc;
        this.objectMapper = objectMapper;
    }

    public void insertApprovalRequest(
            String requestId,
            String caseId,
            String merchantId,
            String orderId,
            String actionType,
            long amountVnd,
            boolean changesBooks,
            boolean requiresDualApproval,
            String status,
            String approver1,
            String approver2,
            String note,
            String draftPayloadJson,
            String createdAt,
            String updatedAt) {
        String sql = """
                INSERT INTO approval_requests (
                    request_id, case_id, merchant_id, order_id, action_type, amount_vnd,
                    changes_books, requires_dual_approval, status, approver_1, approver_2,
                    note, draft_payload_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        appJdbc.sql(sql)
                .params(
                        requestId,
                        caseId,
                        merchantId,
                        orderId,
                        actionType,
                        amountVnd,
                        changesBooks ? 1 : 0,
                        requiresDualApproval ? 1 : 0,
                        status,
                        approver1,
                        approver2,
                        note,
                        draftPayloadJson,
                        createdAt,
                        updatedAt
                )
                .update();
    }

    public int updateApprovalRequest(
            String requestId,
            String merchantId,
            String expectedStatus,
            String status,
            String approver1,
            String approver2,
            String note,
            String updatedAt) {
        String sql = """
                UPDATE approval_requests
                   SET status = ?, approver_1 = ?, approver_2 = ?, note = ?, updated_at = ?
                 WHERE request_id = ? AND merchant_id = ? AND status = ?
                """;
        return appJdbc.sql(sql)
                .params(status, approver1, approver2, note, updatedAt, requestId, merchantId, expectedStatus)
                .update();
    }

    public Optional<ApprovalActionResponseDto> findApprovalByRequestId(String merchantId, String requestId) {
        String sql = """
                SELECT request_id, case_id, merchant_id, order_id, action_type, amount_vnd,
                       changes_books, requires_dual_approval, status, approver_1, approver_2,
                       note, created_at, updated_at
                  FROM approval_requests
                 WHERE merchant_id = ? AND request_id = ?
                """;
        return appJdbc.sql(sql)
                .params(merchantId, requestId)
                .query((rs, rowNum) -> mapApprovalRow(rs))
                .optional();
    }

    public Optional<ApprovalActionResponseDto> findLatestApprovalByOrder(String merchantId, String orderId) {
        String sql = """
                SELECT request_id, case_id, merchant_id, order_id, action_type, amount_vnd,
                       changes_books, requires_dual_approval, status, approver_1, approver_2,
                       note, created_at, updated_at
                  FROM approval_requests
                 WHERE merchant_id = ? AND order_id = ?
                 ORDER BY updated_at DESC, rowid DESC
                 LIMIT 1
                """;
        return appJdbc.sql(sql)
                .params(merchantId, orderId)
                .query((rs, rowNum) -> mapApprovalRow(rs))
                .optional();
    }

    /**
     * Strictly INSERT-only operation on immutable audit_logs table.
     */
    public void insertAuditLog(
            String logId,
            String merchantId,
            String requestId,
            String orderId,
            String actor,
            String actor1,
            String actor2,
            String eventType,
            String action,
            String statusAfter,
            List<String> sourceRecordIds,
            String evidenceSummary,
            String controlNote,
            String detailMasked,
            Map<String, Object> rawJsonMap,
            String createdAt) {
        String sourceRecordsJson = writeJson(sourceRecordIds != null ? sourceRecordIds : List.of());
        String rawJson = writeJson(rawJsonMap != null ? rawJsonMap : Map.of());
        String sql = """
                INSERT INTO audit_logs (
                    log_id, merchant_id, request_id, order_id, actor, event_type,
                    source_records_json, detail_masked, created_at,
                    actor_1, actor_2, action, status_after, evidence_summary, control_note, raw_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        appJdbc.sql(sql)
                .params(
                        logId,
                        merchantId,
                        requestId,
                        orderId,
                        actor,
                        eventType,
                        sourceRecordsJson,
                        detailMasked,
                        createdAt,
                        actor1,
                        actor2,
                        action,
                        statusAfter,
                        evidenceSummary,
                        controlNote,
                        rawJson
                )
                .update();
    }

    public List<AuditLogEntryDto> findAuditLogsByMerchant(
            String merchantId,
            String statusFilter,
            String queryFilter) {
        String sql = """
                SELECT log_id, merchant_id, order_id, actor, event_type,
                       source_records_json, detail_masked, created_at,
                       actor_1, actor_2, action, status_after, evidence_summary, control_note, raw_json
                  FROM audit_logs
                 WHERE merchant_id = ?
                 ORDER BY created_at DESC, rowid DESC
                """;
        List<AuditLogEntryDto> all = appJdbc.sql(sql)
                .param(merchantId)
                .query((rs, rowNum) -> {
                    String logId = rs.getString("log_id");
                    String orderId = rs.getString("order_id");
                    String eventType = rs.getString("event_type");
                    String actor1 = rs.getString("actor_1");
                    String actor2 = rs.getString("actor_2");
                    String action = rs.getString("action");
                    String statusAfter = rs.getString("status_after");
                    String evidenceSummary = rs.getString("evidence_summary");
                    String controlNote = rs.getString("control_note");
                    String detailMasked = rs.getString("detail_masked");
                    String createdAt = rs.getString("created_at");
                    List<String> srcIds = readJsonList(rs.getString("source_records_json"));
                    Map<String, Object> rawMap = readJsonMap(rs.getString("raw_json"));

                    String targetId = (orderId != null && !orderId.isBlank()) ? orderId : merchantId;
                    String approverSummary = buildApproverSummary(actor1, actor2, rs.getString("actor"), eventType);
                    return new AuditLogEntryDto(
                            logId,
                            logId,
                            rs.getString("merchant_id"),
                            orderId,
                            createdAt,
                            targetId,
                            eventType,
                            resolveStatusLabel(eventType),
                            action != null ? action : eventType,
                            statusAfter != null ? statusAfter : eventType,
                            actor1,
                            actor2,
                            srcIds,
                            evidenceSummary != null ? evidenceSummary : detailMasked,
                            approverSummary,
                            resolveControlNote(controlNote, detailMasked, eventType),
                            rawMap
                    );
                })
                .list();

        return all.stream()
                .filter(entry -> statusFilter == null || statusFilter.isBlank()
                        || "ALL".equalsIgnoreCase(statusFilter.strip())
                        || statusFilter.strip().equalsIgnoreCase(entry.status()))
                .filter(entry -> {
                    if (queryFilter == null || queryFilter.isBlank()) {
                        return true;
                    }
                    String q = queryFilter.strip().toLowerCase();
                    return (entry.targetId() != null && entry.targetId().toLowerCase().contains(q))
                            || (entry.logId() != null && entry.logId().toLowerCase().contains(q))
                            || (entry.evidenceSummary() != null && entry.evidenceSummary().toLowerCase().contains(q));
                })
                .toList();
    }

    public void insertConsent(
            String consentId,
            String merchantId,
            boolean consentGranted,
            String consentedBy,
            String purpose,
            String consentedAt) {
        String sql = """
                INSERT INTO merchant_consents (
                    consent_id, merchant_id, consent_granted, consented_by, purpose, consented_at
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        appJdbc.sql(sql)
                .params(
                        consentId,
                        merchantId,
                        consentGranted ? 1 : 0,
                        consentedBy,
                        purpose,
                        consentedAt
                )
                .update();
    }

    public Optional<ConsentStatusResponseDto> findLatestConsentByMerchant(String merchantId) {
        String sql = """
                SELECT consent_id, merchant_id, consent_granted, consented_by, purpose, consented_at
                  FROM merchant_consents
                 WHERE merchant_id = ?
                 ORDER BY consented_at DESC, rowid DESC
                 LIMIT 1
                """;
        return appJdbc.sql(sql)
                .param(merchantId)
                .query((rs, rowNum) -> {
                    boolean granted = rs.getInt("consent_granted") == 1;
                    return new ConsentStatusResponseDto(
                            rs.getString("consent_id"),
                            rs.getString("merchant_id"),
                            granted,
                            rs.getString("consented_by"),
                            rs.getString("purpose"),
                            rs.getString("consented_at"),
                            granted ? "CONSENT_GRANTED" : "CONSENT_REVOKED"
                    );
                })
                .optional();
    }

    private ApprovalActionResponseDto mapApprovalRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        boolean changesBooks = rs.getInt("changes_books") == 1;
        int requiredLevels = rs.getInt("requires_dual_approval") == 1 ? 2 : 1;
        return new ApprovalActionResponseDto(
                rs.getString("request_id"),
                rs.getString("case_id"),
                rs.getString("merchant_id"),
                rs.getString("order_id"),
                rs.getString("action_type"),
                rs.getLong("amount_vnd"),
                changesBooks,
                changesBooks,
                requiredLevels,
                rs.getString("status"),
                rs.getString("approver_1"),
                rs.getString("approver_2"),
                rs.getString("note"),
                null,
                rs.getString("created_at"),
                rs.getString("updated_at")
        );
    }

    private String buildApproverSummary(String actor1, String actor2, String actorFallback, String eventType) {
        if (actor1 != null && !actor1.isBlank() && actor2 != null && !actor2.isBlank()) {
            if ("BLOCKED_409".equals(eventType)) {
                return actor1 + " → " + actor2 + " (Bị chặn)";
            }
            return actor1 + " → " + actor2 + " ✓";
        }
        if (actor1 != null && !actor1.isBlank()) {
            return "BLOCKED_409".equals(eventType) ? actor1 + " → Thiếu cấp 2!" : actor1 + " ✓";
        }
        String fallback = actorFallback != null ? actorFallback.strip() : "";
        if ("SYSTEM_GUARD".equalsIgnoreCase(fallback) || "BLOCKED_409".equals(eventType)) {
            return SYSTEM_AUTO_BLOCK_LABEL;
        }
        if (fallback.isEmpty() || "SYSTEM".equalsIgnoreCase(fallback)) {
            return "PROPOSED".equals(eventType) ? "Chưa có người duyệt" : "Hệ thống";
        }
        return actorFallback;
    }

    private String resolveStatusLabel(String eventType) {
        if (eventType == null || eventType.isBlank()) {
            return "Sự kiện hệ thống";
        }
        return switch (eventType.strip()) {
            case "APPROVED_SIMULATED" -> "Đã duyệt (Mô phỏng)";
            case "PENDING_SECOND_APPROVAL" -> "Chờ người duyệt cấp 2";
            case "PROPOSED" -> "Đề xuất chờ duyệt";
            case "REJECTED" -> "Đã từ chối";
            case "BLOCKED_409" -> "Bị chặn duyệt (409)";
            case "CONSENT_GRANTED" -> "Đã đồng ý chia sẻ doanh thu";
            case "CONSENT_REVOKED" -> "Đã rút lại quyền chia sẻ";
            case "AI_DRAFT" -> "AI tạo bản nháp";
            case "RECON_DONE" -> "Hoàn tất đối soát";
            case "AUTH_LOGIN" -> "Đăng nhập hệ thống";
            case "AUTH_LOGOUT_REVOKED" -> "Đăng xuất (Thu hồi phiên)";
            case "AUTH_REGISTERED" -> "Đăng ký tài khoản";
            case "AUTH_REFRESH_REUSE_REVOKED" -> "Cảnh báo dùng lại phiên (Đã khóa)";
            case "AUTH_REVOKE_ALL" -> "Đăng xuất tất cả thiết bị";
            default -> "Sự kiện hệ thống";
        };
    }

    private String resolveControlNote(String controlNote, String detailMasked, String eventType) {
        String candidate = (controlNote != null && !controlNote.isBlank())
                ? controlNote.strip()
                : (detailMasked != null && !detailMasked.isBlank() ? detailMasked.strip() : "");
        if (candidate.isEmpty()) {
            return mapTechnicalCodeToControlNote(eventType != null ? eventType.strip() : "", "Kiểm soát hệ thống");
        }
        String mapped = mapTechnicalCodeToControlNote(candidate, null);
        if (mapped != null) {
            return mapped;
        }
        if (UPPER_SNAKE_CODE_PATTERN.matcher(candidate).matches()) {
            return mapTechnicalCodeToControlNote(eventType != null ? eventType.strip() : "", "Kiểm soát hệ thống");
        }
        return candidate;
    }

    private String mapTechnicalCodeToControlNote(String code, String defaultText) {
        return switch (code) {
            case "AUTH_LOGIN" -> "Xác thực phiên hợp lệ";
            case "AUTH_LOGOUT_REVOKED" -> "Đã thu hồi phiên đăng nhập";
            case "AUTH_REGISTERED" -> "Khởi tạo tài khoản hợp lệ";
            case "AUTH_REFRESH_REUSE_REVOKED" -> "Khóa phiên do tái sử dụng token";
            case "AUTH_REVOKE_ALL" -> "Thu hồi toàn bộ phiên đăng nhập";
            case "IN_TRANSIT_LOCKED_409" -> "Khóa thao tác đơn đang trong hạn quyết toán";
            case "NO_ACTION_ORDER_409" -> "Chặn thao tác do đơn đã khớp hoàn toàn";
            case "MAKER_CHECKER_CONFLICT_409" -> "Kiểm soát Maker-Checker chặn xung đột duyệt (409)";
            case "SYSTEM_GUARD" -> SYSTEM_AUTO_BLOCK_LABEL;
            case "CONSENT_GRANTED" -> "Mở khóa Verified Revenue";
            case "CONSENT_REVOKED" -> "Khóa lại Verified Revenue";
            case "RECON_DONE" -> "Hoàn tất đối soát tất định";
            case "AI_DRAFT" -> "AI tạo bản nháp (Propose-Only)";
            default -> defaultText;
        };
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private List<String> readJsonList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, STRING_LIST_TYPE);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
