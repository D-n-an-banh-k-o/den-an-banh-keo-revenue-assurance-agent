package com.dabk.revenueassurance.security;

import com.dabk.revenueassurance.domain.dto.ApprovalActionResponseDto;
import com.dabk.revenueassurance.domain.dto.ApproveOrderRequestDto;
import com.dabk.revenueassurance.domain.dto.CreateApprovalRequestDto;
import com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto;
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.exception.ApprovalConflictException;
import com.dabk.revenueassurance.domain.exception.BadRequestException;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.domain.exception.TenantForbiddenException;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.repository.AppStateRepository;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.service.EvidenceBuilderSupport;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService.Snapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enforces Propose-Only & Maker-Checker 1-2 level approval rules (Mục 6.4 / RULE-02 / Issue #38).
 * - Blocks IN_TRANSIT / NONE orders with 409 Conflict.
 * - Requires 2 distinct approvers when abs(exposure) > 1,000,000 VND OR changesBooks == true
 *   (including household merchant cases like MCH-002 / ORD-01386).
 * - Persists every attempt (including BLOCKED_409) to immutable INSERT-only audit_logs.
 */
@Service
public class ApprovalGuardService {

    public static final long DUAL_APPROVAL_THRESHOLD_VND = 1_000_000L;
    private static final Set<String> ALLOWED_PROPOSE_ACTION_TYPES = Set.of(
            "PROPOSE_CLAIM_RECOVERY",
            "PROPOSE_CUSTOMER_REFUND",
            "PROPOSE_BOOK_ADJUSTMENT",
            "PROPOSE_BANK_RECON_ADJUSTMENT",
            "PROPOSE_CARRIER_DISPUTE"
    );

    private final ReconciliationSnapshotService snapshotService;
    private final EvidenceBuilderSupport evidenceSupport;
    private final AppStateRepository appStateRepository;
    private final PiiMasker piiMasker;
    private final ObjectMapper objectMapper;

    public ApprovalGuardService(
            ReconciliationSnapshotService snapshotService,
            EvidenceBuilderSupport evidenceSupport,
            AppStateRepository appStateRepository,
            PiiMasker piiMasker,
            ObjectMapper objectMapper) {
        this.snapshotService = snapshotService;
        this.evidenceSupport = evidenceSupport;
        this.appStateRepository = appStateRepository;
        this.piiMasker = piiMasker;
        this.objectMapper = objectMapper;
    }

    /**
     * Unified order-level approval endpoint (POST /api/merchants/{merchantId}/orders/{orderId}/approve).
     */
    @Transactional(noRollbackFor = ApprovalConflictException.class)
    public ApprovalActionResponseDto approveOrder(
            String merchantId,
            String orderId,
            ApproveOrderRequestDto request) {
        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, orderId);
        EvidenceRecordsDto ev = evidenceSupport.buildEvidenceRecords(snapshot, c);

        if (!c.isException()) {
            String statusAfter = c.rootCauseCode() == RootCauseCode.IN_TRANSIT ? "IN_TRANSIT" : "NONE";
            String code = c.rootCauseCode() == RootCauseCode.IN_TRANSIT
                    ? "IN_TRANSIT_LOCKED_409"
                    : "NO_ACTION_ORDER_409";
            String msg = c.rootCauseCode() == RootCauseCode.IN_TRANSIT
                    ? "HTTP 409 Conflict: Đơn " + orderId + " đang ở trạng thái IN_TRANSIT (chưa quá hạn), khóa tạo đề xuất và phê duyệt."
                    : "HTTP 409 Conflict: Đơn " + orderId + " đã khớp (NONE), không có ngoại lệ để phê duyệt.";
            recordBlocked409Audit(merchantId, null, c, ev, statusAfter, null, null, code, msg);
            throw new ApprovalConflictException(code, merchantId, orderId, 0, msg);
        }

        boolean changesBooks = isChangesBooks(c);
        int requiredLevels = computeRequiredLevels(c, changesBooks);

        var latestOpt = appStateRepository.findLatestApprovalByOrder(merchantId, orderId);
        if (latestOpt.isPresent() && "APPROVED_SIMULATED".equals(latestOpt.get().status())) {
            String msg = "HTTP 409 Conflict: Đơn " + orderId + " đã được phê duyệt mô phỏng trước đó ("
                    + latestOpt.get().requestId() + ").";
            recordBlocked409Audit(merchantId, latestOpt.get().requestId(), c, ev, "APPROVED_SIMULATED",
                    latestOpt.get().approver1(), latestOpt.get().approver2(), "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
        }

        String actionType = resolveActionType(c, request != null ? request.actionType() : null);
        String maskedNote = request != null && request.note() != null
                ? piiMasker.maskFreeText(request.note().strip())
                : "";

        String a1 = cleanName(request != null ? firstNonBlank(request.approver1(), request.approverName()) : null);
        String a2 = cleanName(request != null ? request.approver2() : null);

        if (a1.isEmpty()) {
            String msg = "HTTP 409 Conflict: Thiếu tên Người duyệt 1 (Maker).";
            recordBlocked409Audit(merchantId, null, c, ev, "PROPOSED", null, null, "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
        }

        if (requiredLevels == 2) {
            if (a2.isEmpty()) {
                String msg = "HTTP 409 Conflict: Hành động cần duyệt 2 cấp (> 1.000.000 VND hoặc sửa sổ sách). Thiếu người duyệt thứ 2.";
                recordBlocked409Audit(merchantId, null, c, ev, "PROPOSED", a1, null, "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
            }
            if (normalizeName(a1).equals(normalizeName(a2))) {
                String msg = "HTTP 409 Conflict: Người duyệt 1 và Người duyệt 2 không được trùng tên (" + a1 + ").";
                recordBlocked409Audit(merchantId, null, c, ev, "PROPOSED", a1, a2, "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
            }
        }

        String now = nowIsoVn();
        String requestId = "APR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String draftPayloadJson = buildDraftPayloadJson(c, ev, actionType, maskedNote);

        appStateRepository.insertApprovalRequest(
                requestId,
                c.caseId(),
                merchantId,
                orderId,
                actionType,
                c.openExposureVnd(),
                changesBooks,
                requiredLevels == 2,
                "APPROVED_SIMULATED",
                a1,
                requiredLevels == 2 ? a2 : null,
                maskedNote,
                draftPayloadJson,
                now,
                now
        );

        String auditId = recordApprovalAudit(
                merchantId,
                requestId,
                c,
                ev,
                "APPROVED_SIMULATED",
                "APPROVE_ORDER",
                "APPROVED_SIMULATED",
                a1,
                requiredLevels == 2 ? a2 : null,
                "Đạt " + requiredLevels + " cấp duyệt",
                "Phê duyệt mô phỏng " + orderId + " (" + c.rootCauseCode().name() + ") ở trạng thái APPROVED_SIMULATED."
        );

        return new ApprovalActionResponseDto(
                requestId,
                c.caseId(),
                merchantId,
                orderId,
                actionType,
                c.openExposureVnd(),
                changesBooks,
                changesBooks,
                requiredLevels,
                "APPROVED_SIMULATED",
                a1,
                requiredLevels == 2 ? a2 : null,
                maskedNote,
                auditId,
                now,
                now
        );
    }

    /**
     * Step 1 of multi-step state machine: creates a PROPOSED approval request (SDA.md 4.2 & 5.2).
     */
    @Transactional(noRollbackFor = ApprovalConflictException.class)
    public ApprovalActionResponseDto createProposal(String merchantId, CreateApprovalRequestDto request) {
        if (request == null || request.orderId() == null || request.orderId().isBlank()) {
            throw new BadRequestException("orderId is required.");
        }
        String orderId = request.orderId().strip();
        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, orderId);
        EvidenceRecordsDto ev = evidenceSupport.buildEvidenceRecords(snapshot, c);

        if (!c.isException()) {
            String statusAfter = c.rootCauseCode() == RootCauseCode.IN_TRANSIT ? "IN_TRANSIT" : "NONE";
            String code = c.rootCauseCode() == RootCauseCode.IN_TRANSIT
                    ? "IN_TRANSIT_LOCKED_409"
                    : "NO_ACTION_ORDER_409";
            String msg = "HTTP 409 Conflict: Không thể tạo đề xuất cho đơn " + orderId
                    + " (" + c.rootCauseCode().name() + ").";
            recordBlocked409Audit(merchantId, null, c, ev, statusAfter, null, null, code, msg);
            throw new ApprovalConflictException(code, merchantId, orderId, 0, msg);
        }

        boolean changesBooks = isChangesBooks(c);
        int requiredLevels = computeRequiredLevels(c, changesBooks);

        var latestOpt = appStateRepository.findLatestApprovalByOrder(merchantId, orderId);
        if (latestOpt.isPresent()) {
            String existingStatus = latestOpt.get().status();
            if ("APPROVED_SIMULATED".equals(existingStatus)) {
                String msg = "HTTP 409 Conflict: Đơn " + orderId + " đã được phê duyệt mô phỏng ("
                        + latestOpt.get().requestId() + "), không thể tạo đề xuất mới.";
                recordBlocked409Audit(merchantId, latestOpt.get().requestId(), c, ev, existingStatus,
                        latestOpt.get().approver1(), latestOpt.get().approver2(), "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
            }
            if ("PROPOSED".equals(existingStatus) || "PENDING_SECOND_APPROVAL".equals(existingStatus)) {
                String msg = "HTTP 409 Conflict: Đơn " + orderId + " đã có đề xuất đang chờ xử lý ("
                        + latestOpt.get().requestId() + " - " + existingStatus + ").";
                recordBlocked409Audit(merchantId, latestOpt.get().requestId(), c, ev, existingStatus,
                        latestOpt.get().approver1(), latestOpt.get().approver2(), "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException("MAKER_CHECKER_CONFLICT_409", merchantId, orderId, requiredLevels, msg);
            }
        }
        String actionType = resolveActionType(c, request.actionType());
        String maskedNote = request.note() != null ? piiMasker.maskFreeText(request.note().strip()) : "";
        String now = nowIsoVn();
        String requestId = "APR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String draftPayloadJson = buildDraftPayloadJson(c, ev, actionType, maskedNote);

        String a1 = cleanName(request.approver1());
        String initialStatus = !a1.isEmpty() && requiredLevels == 2 ? "PENDING_SECOND_APPROVAL" : "PROPOSED";

        appStateRepository.insertApprovalRequest(
                requestId,
                c.caseId(),
                merchantId,
                orderId,
                actionType,
                c.openExposureVnd(),
                changesBooks,
                requiredLevels == 2,
                initialStatus,
                a1.isEmpty() ? null : a1,
                null,
                maskedNote,
                draftPayloadJson,
                now,
                now
        );

        String auditId = recordApprovalAudit(
                merchantId,
                requestId,
                c,
                ev,
                initialStatus,
                "CREATE_PROPOSAL",
                initialStatus,
                a1.isEmpty() ? null : a1,
                null,
                "Khởi tạo đề xuất (" + requiredLevels + " cấp)",
                "Tạo đề xuất Propose-Only cho đơn " + orderId + " ở trạng thái " + initialStatus + "."
        );

        return new ApprovalActionResponseDto(
                requestId,
                c.caseId(),
                merchantId,
                orderId,
                actionType,
                c.openExposureVnd(),
                changesBooks,
                changesBooks,
                requiredLevels,
                initialStatus,
                a1.isEmpty() ? null : a1,
                null,
                maskedNote,
                auditId,
                now,
                now
        );
    }

    /**
     * Multi-step state machine transition:
     * PROPOSED -> APPROVED_SIMULATED (1-level) OR PENDING_SECOND_APPROVAL (2-level step 1)
     * PENDING_SECOND_APPROVAL -> APPROVED_SIMULATED (2-level step 2, approver2 != approver1).
     */
    @Transactional(noRollbackFor = ApprovalConflictException.class)
    public ApprovalActionResponseDto advanceApproval(
            String merchantId,
            String requestId,
            ApproveOrderRequestDto request) {
        ApprovalActionResponseDto existing = appStateRepository.findApprovalByRequestId(merchantId, requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Approval request not found: " + requestId));

        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, existing.orderId());
        EvidenceRecordsDto ev = evidenceSupport.buildEvidenceRecords(snapshot, c);

        if ("APPROVED_SIMULATED".equals(existing.status()) || "REJECTED".equals(existing.status())) {
            String msg = "HTTP 409 Conflict: Đề xuất " + requestId + " đã kết thúc ở trạng thái " + existing.status() + ".";
            recordBlocked409Audit(
                    merchantId, requestId, c, ev, existing.status(),
                    existing.approver1(), existing.approver2(), "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException(
                    "MAKER_CHECKER_CONFLICT_409",
                    merchantId,
                    existing.orderId(),
                    existing.requiredLevels(),
                    msg
            );
        }

        String actor = cleanName(request != null
                ? firstNonBlank(request.approverName(),
                        "PENDING_SECOND_APPROVAL".equals(existing.status()) ? request.approver2() : request.approver1())
                : null);
        String maskedNote = request != null && request.note() != null
                ? piiMasker.maskFreeText(request.note().strip())
                : existing.note();
        String now = nowIsoVn();

        if ("PROPOSED".equals(existing.status())) {
            if (actor.isEmpty()) {
                String msg = "HTTP 409 Conflict: Thiếu tên Người duyệt 1.";
                recordBlocked409Audit(
                        merchantId, requestId, c, ev, existing.status(), null, null, "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException(
                        "MAKER_CHECKER_CONFLICT_409", merchantId, existing.orderId(), existing.requiredLevels(), msg);
            }
            if (existing.requiredLevels() == 1) {
                updateApprovalStatusOrThrow(
                        requestId, merchantId, existing.status(), "APPROVED_SIMULATED",
                        actor, null, maskedNote, now, existing.orderId(), 1);
                String auditId = recordApprovalAudit(
                        merchantId, requestId, c, ev, "APPROVED_SIMULATED", "APPROVE_STEP_1",
                        "APPROVED_SIMULATED", actor, null, "Đạt 1 cấp duyệt",
                        "Hoàn tất duyệt 1 cấp cho đề xuất " + requestId + ".");
                return copyWithStatus(existing, "APPROVED_SIMULATED", actor, null, maskedNote, auditId, now);
            }

            if (Boolean.TRUE.equals(request != null ? request.skipSecondApproval() : null)) {
                String msg = "HTTP 409 Conflict: Không thể bỏ qua bước duyệt cấp 2 cho hành động > 1.000.000 VND hoặc sửa sổ sách.";
                recordBlocked409Audit(
                        merchantId, requestId, c, ev, existing.status(), actor, null, "MAKER_CHECKER_CONFLICT_409", msg);
                throw new ApprovalConflictException(
                        "MAKER_CHECKER_CONFLICT_409", merchantId, existing.orderId(), 2, msg);
            }

            String explicitA2 = cleanName(request != null ? request.approver2() : null);
            if (!explicitA2.isEmpty()) {
                if (normalizeName(actor).equals(normalizeName(explicitA2))) {
                    String msg = "HTTP 409 Conflict: Người duyệt 1 và Người duyệt 2 không được trùng tên (" + actor + ").";
                    recordBlocked409Audit(
                            merchantId, requestId, c, ev, existing.status(),
                            actor, explicitA2, "MAKER_CHECKER_CONFLICT_409", msg);
                    throw new ApprovalConflictException(
                            "MAKER_CHECKER_CONFLICT_409", merchantId, existing.orderId(), 2, msg);
                }
                updateApprovalStatusOrThrow(
                        requestId, merchantId, existing.status(), "APPROVED_SIMULATED",
                        actor, explicitA2, maskedNote, now, existing.orderId(), 2);
                String auditId = recordApprovalAudit(
                        merchantId, requestId, c, ev, "APPROVED_SIMULATED", "APPROVE_DUAL",
                        "APPROVED_SIMULATED", actor, explicitA2, "Đạt 2 cấp duyệt",
                        "Hoàn tất duyệt 2 cấp cho đề xuất " + requestId + ".");
                return copyWithStatus(existing, "APPROVED_SIMULATED", actor, explicitA2, maskedNote, auditId, now);
            }

            updateApprovalStatusOrThrow(
                    requestId, merchantId, existing.status(), "PENDING_SECOND_APPROVAL",
                    actor, null, maskedNote, now, existing.orderId(), 2);
            String auditId = recordApprovalAudit(
                    merchantId, requestId, c, ev, "PENDING_SECOND_APPROVAL", "APPROVE_STEP_1",
                    "PENDING_SECOND_APPROVAL", actor, null, "Đã duyệt cấp 1 — Chờ cấp 2",
                    "Đề xuất " + requestId + " đã qua cấp 1, chuyển sang PENDING_SECOND_APPROVAL.");
            return copyWithStatus(existing, "PENDING_SECOND_APPROVAL", actor, null, maskedNote, auditId, now);
        }

        // Current status is PENDING_SECOND_APPROVAL
        if (actor.isEmpty()) {
            String msg = "HTTP 409 Conflict: Thiếu tên Người duyệt 2 (Checker).";
            recordBlocked409Audit(
                    merchantId, requestId, c, ev, existing.status(),
                    existing.approver1(), null, "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException(
                    "MAKER_CHECKER_CONFLICT_409", merchantId, existing.orderId(), 2, msg);
        }
        if (normalizeName(existing.approver1()).equals(normalizeName(actor))) {
            String msg = "HTTP 409 Conflict: Người duyệt 2 không được trùng tên Người duyệt 1 (" + existing.approver1() + ").";
            recordBlocked409Audit(
                    merchantId, requestId, c, ev, existing.status(),
                    existing.approver1(), actor, "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException(
                    "MAKER_CHECKER_CONFLICT_409", merchantId, existing.orderId(), 2, msg);
        }

        updateApprovalStatusOrThrow(
                requestId, merchantId, existing.status(), "APPROVED_SIMULATED",
                existing.approver1(), actor, maskedNote, now, existing.orderId(), 2);
        String auditId = recordApprovalAudit(
                merchantId, requestId, c, ev, "APPROVED_SIMULATED", "APPROVE_STEP_2",
                "APPROVED_SIMULATED", existing.approver1(), actor, "Đạt 2 cấp duyệt",
                "Hoàn tất duyệt cấp 2 cho đề xuất " + requestId + ".");
        return copyWithStatus(existing, "APPROVED_SIMULATED", existing.approver1(), actor, maskedNote, auditId, now);
    }

    @Transactional(noRollbackFor = ApprovalConflictException.class)
    public ApprovalActionResponseDto rejectApproval(
            String merchantId,
            String requestId,
            ApproveOrderRequestDto request) {
        ApprovalActionResponseDto existing = appStateRepository.findApprovalByRequestId(merchantId, requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Approval request not found: " + requestId));

        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, existing.orderId());
        EvidenceRecordsDto ev = evidenceSupport.buildEvidenceRecords(snapshot, c);

        if ("APPROVED_SIMULATED".equals(existing.status()) || "REJECTED".equals(existing.status())) {
            String msg = "HTTP 409 Conflict: Đề xuất " + requestId + " đã kết thúc ở trạng thái "
                    + existing.status() + ", không thể từ chối.";
            recordBlocked409Audit(
                    merchantId, requestId, c, ev, existing.status(),
                    existing.approver1(), existing.approver2(), "MAKER_CHECKER_CONFLICT_409", msg);
            throw new ApprovalConflictException(
                    "MAKER_CHECKER_CONFLICT_409",
                    merchantId,
                    existing.orderId(),
                    existing.requiredLevels(),
                    msg
            );
        }

        String actor = cleanName(request != null ? firstNonBlank(request.approverName(), request.approver1()) : null);
        if (actor.isEmpty()) {
            throw new BadRequestException("approverName is required to reject an approval request.");
        }
        String maskedNote = request != null && request.note() != null
                ? piiMasker.maskFreeText(request.note().strip())
                : "Rejected by " + actor;
        String now = nowIsoVn();

        updateApprovalStatusOrThrow(
                requestId, merchantId, existing.status(), "REJECTED",
                existing.approver1(), existing.approver2(), maskedNote, now,
                existing.orderId(), existing.requiredLevels());
        String auditId = recordApprovalAudit(
                merchantId, requestId, c, ev, "REJECTED", "REJECT_APPROVAL",
                "REJECTED", actor, null, "Từ chối đề xuất",
                "Từ chối đề xuất " + requestId + ": " + maskedNote);
        return copyWithStatus(existing, "REJECTED", existing.approver1(), existing.approver2(), maskedNote, auditId, now);
    }

    private ReconciliationCaseResult requireOwnedCase(Snapshot snapshot, String merchantId, String orderId) {
        ReconciliationCaseResult c = snapshot.casesByOrderId().get(orderId);
        if (c == null) {
            throw new ResourceNotFoundException("Order not found: " + orderId);
        }
        if (!c.merchantId().equals(merchantId)) {
            throw new TenantForbiddenException(
                    merchantId,
                    merchantId,
                    "403 Forbidden: Truy cập chéo bị chặn. Đơn " + orderId + " không thuộc merchant (" + merchantId + ")."
            );
        }
        return c;
    }

    private boolean isChangesBooks(ReconciliationCaseResult c) {
        return c.affectsBooks() || c.rootCauseCode().defaultAffectsBooks();
    }

    private int computeRequiredLevels(ReconciliationCaseResult c, boolean changesBooks) {
        if (Math.abs(c.openExposureVnd()) > DUAL_APPROVAL_THRESHOLD_VND || changesBooks) {
            return 2;
        }
        return Math.max(1, c.approvalRequiredLevels());
    }

    private String resolveActionType(ReconciliationCaseResult c, String requestedType) {
        if (requestedType != null && !requestedType.isBlank()) {
            String candidate = requestedType.strip().toUpperCase(Locale.ROOT);
            if (!ALLOWED_PROPOSE_ACTION_TYPES.contains(candidate)) {
                throw new BadRequestException(
                        "Unsupported actionType (Propose-Only whitelist only): " + candidate);
            }
            return candidate;
        }
        if (c.openExposureVnd() < 0) {
            return "PROPOSE_CUSTOMER_REFUND";
        }
        if (c.openExposureVnd() > 0) {
            return "PROPOSE_CLAIM_RECOVERY";
        }
        return "PROPOSE_BOOK_ADJUSTMENT";
    }

    private void updateApprovalStatusOrThrow(
            String requestId,
            String merchantId,
            String expectedStatus,
            String newStatus,
            String approver1,
            String approver2,
            String note,
            String updatedAt,
            String orderId,
            int requiredLevels) {
        int updated = appStateRepository.updateApprovalRequest(
                requestId, merchantId, expectedStatus, newStatus, approver1, approver2, note, updatedAt);
        if (updated == 0) {
            throw new ApprovalConflictException(
                    "MAKER_CHECKER_CONFLICT_409",
                    merchantId,
                    orderId,
                    requiredLevels,
                    "HTTP 409 Conflict: Trạng thái đề xuất " + requestId + " đã bị thay đổi trước đó."
            );
        }
    }

    private void recordBlocked409Audit(
            String merchantId,
            String requestId,
            ReconciliationCaseResult c,
            EvidenceRecordsDto ev,
            String statusAfter,
            String actor1,
            String actor2,
            String reasonCode,
            String detail) {
        recordApprovalAudit(
                merchantId,
                requestId,
                c,
                ev,
                "BLOCKED_409",
                reasonCode,
                statusAfter,
                actor1,
                actor2,
                "Chặn lỗi 409",
                detail
        );
    }

    private String recordApprovalAudit(
            String merchantId,
            String requestId,
            ReconciliationCaseResult c,
            EvidenceRecordsDto ev,
            String eventType,
            String action,
            String statusAfter,
            String actor1,
            String actor2,
            String controlNote,
            String detail) {
        String logId = "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        List<String> sourceRecordIds = collectSourceRecordIds(ev);
        Map<String, Object> rawJson = new LinkedHashMap<>();
        rawJson.put("audit_id", logId);
        rawJson.put("merchant_id", merchantId);
        rawJson.put("order_id", c.orderId());
        rawJson.put("root_cause_code", c.rootCauseCode().name());
        rawJson.put("action", action);
        rawJson.put("status_after", statusAfter);
        rawJson.put("exposure_vnd", c.openExposureVnd());
        rawJson.put("actor_1", actor1);
        rawJson.put("actor_2", actor2);
        rawJson.put("source_record_ids", sourceRecordIds);
        rawJson.put("buyer", PiiMasker.BUYER_NAME_MASKED);
        rawJson.put("account", PiiMasker.ACCOUNT_MASKED);

        String actorSummary = (actor1 != null && !actor1.isBlank())
                ? actor1
                : ("BLOCKED_409".equals(eventType) ? "Hệ thống tự động chặn" : "Hệ thống");
        appStateRepository.insertAuditLog(
                logId,
                merchantId,
                requestId,
                c.orderId(),
                actorSummary,
                actor1,
                actor2,
                eventType,
                action,
                statusAfter,
                sourceRecordIds,
                ev.maskedEvidenceSummary(),
                controlNote,
                piiMasker.maskFreeText(detail),
                rawJson,
                nowIsoVn()
        );
        return logId;
    }

    private List<String> collectSourceRecordIds(EvidenceRecordsDto ev) {
        List<String> ids = new ArrayList<>();
        ids.add(ev.orderId());
        if (ev.contractId() != null) {
            ids.add(ev.contractId());
        }
        ids.addAll(ev.paymentIds());
        ids.addAll(ev.shipmentIds());
        ids.addAll(ev.refundIds());
        ids.addAll(ev.settlementIds());
        ids.addAll(ev.bankStatementIds());
        ids.addAll(ev.glJournalIds());
        ids.addAll(ev.ticketIds());
        return ids.stream().distinct().toList();
    }

    private String buildDraftPayloadJson(
            ReconciliationCaseResult c,
            EvidenceRecordsDto ev,
            String actionType,
            String maskedNote) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("orderId", c.orderId());
            payload.put("merchantId", c.merchantId());
            payload.put("rootCauseCode", c.rootCauseCode().name());
            payload.put("actionType", actionType);
            payload.put("openExposureVnd", c.openExposureVnd());
            payload.put("proposeOnly", true);
            payload.put("note", maskedNote);
            payload.put("evidenceSummary", ev.maskedEvidenceSummary());
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private ApprovalActionResponseDto copyWithStatus(
            ApprovalActionResponseDto existing,
            String newStatus,
            String approver1,
            String approver2,
            String note,
            String auditLogId,
            String updatedAt) {
        return new ApprovalActionResponseDto(
                existing.requestId(),
                existing.caseId(),
                existing.merchantId(),
                existing.orderId(),
                existing.actionType(),
                existing.amountVnd(),
                existing.changesBooks(),
                existing.affectsBooks(),
                existing.requiredLevels(),
                newStatus,
                approver1,
                approver2,
                note,
                auditLogId,
                existing.createdAt(),
                updatedAt
        );
    }

    private String cleanName(String value) {
        if (value == null) {
            return "";
        }
        String collapsed = value.strip().replaceAll("\\s+", " ");
        return collapsed.isEmpty() ? "" : piiMasker.maskFreeText(collapsed);
    }

    private String normalizeName(String value) {
        return Normalizer.normalize(cleanName(value), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary;
        }
        return fallback;
    }

    private String nowIsoVn() {
        return OffsetDateTime.now(JdbcValueHelper.VN_ZONE)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
