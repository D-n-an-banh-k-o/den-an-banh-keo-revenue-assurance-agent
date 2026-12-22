package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.dto.EvidenceRecordsDto;
import com.dabk.revenueassurance.domain.dto.OrderDetailResponse;
import com.dabk.revenueassurance.domain.dto.OrderDetailResponse.AiExplainBlockDto;
import com.dabk.revenueassurance.domain.dto.OrderDetailResponse.EvidenceLayerRowDto;
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.exception.ResourceNotFoundException;
import com.dabk.revenueassurance.domain.exception.TenantForbiddenException;
import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.CodShipmentRecord;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.GlJournalRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OpsTicketRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.engine.ContractFeeCalculator;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.ContractualAmounts;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.SelectedContract;
import com.dabk.revenueassurance.engine.SandboxCalendar;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.security.PiiMasker;
import com.dabk.revenueassurance.service.ReconciliationSnapshotService.Snapshot;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Deterministic Order Evidence & Traceability service (MS3-01 / Issue #27).
 * Produces 100% PII-masked evidence layers and evidence_records ready for Layer-2 AI.
 */
@Service
public class OrderEvidenceService {

    private final ReconciliationSnapshotService snapshotService;
    private final EvidenceBuilderSupport evidenceSupport;
    private final ContractFeeCalculator feeCalculator;
    private final SandboxCalendar sandboxCalendar;

    public OrderEvidenceService(
            ReconciliationSnapshotService snapshotService,
            EvidenceBuilderSupport evidenceSupport,
            ContractFeeCalculator feeCalculator,
            SandboxCalendar sandboxCalendar) {
        this.snapshotService = snapshotService;
        this.evidenceSupport = evidenceSupport;
        this.feeCalculator = feeCalculator;
        this.sandboxCalendar = sandboxCalendar;
    }

    public Map<String, Object> buildAiExplainDynamicContext(String merchantId, String orderId) {
        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, orderId);

        Integer overdueDays = null;
        if (c.rootCauseCode() != RootCauseCode.IN_TRANSIT
                && c.graceDeadline() != null
                && SandboxCalendar.AS_OF_DATE.isAfter(c.graceDeadline())) {
            overdueDays = (int) ChronoUnit.DAYS.between(c.graceDeadline(), SandboxCalendar.AS_OF_DATE);
        }

        ArSubledgerRecord ar = snapshot.arByOrderId().get(orderId);
        Long feeBookedVnd = ar != null ? ar.feeBookedVnd() : null;

        Long contractualFeeVnd = computeContractualFeeVnd(snapshot, c);
        Long feeDiffVnd = computeFeeDiffVnd(snapshot, c, contractualFeeVnd, feeBookedVnd);
        Long grossRefundVnd = computeGrossRefundVnd(snapshot, c);
        List<Map<String, Object>> opsTickets = buildMaskedOpsTickets(snapshot, orderId);

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("overdueDays", overdueDays);
        ctx.put("feeBookedVnd", feeBookedVnd);
        ctx.put("contractualFeeVnd", contractualFeeVnd);
        ctx.put("feeDiffVnd", feeDiffVnd);
        ctx.put("grossRefundVnd", grossRefundVnd);
        ctx.put("opsTickets", opsTickets);
        return ctx;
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
                    "403 Forbidden: Truy cập chéo bị chặn. Đơn " + orderId + " không thuộc merchant (" + merchantId + ").");
        }
        return c;
    }

    public OrderDetailResponse getOrderDetail(String merchantId, String orderId) {
        Snapshot snapshot = snapshotService.getSnapshot();
        ReconciliationCaseResult c = requireOwnedCase(snapshot, merchantId, orderId);

        OrderRecord order = snapshot.ordersById().get(orderId);
        MerchantRecord merchant = snapshot.merchantsById().get(merchantId);
        EvidenceRecordsDto evidenceRecords = evidenceSupport.buildEvidenceRecords(snapshot, c);

        boolean inTransit = c.rootCauseCode() == RootCauseCode.IN_TRANSIT;
        String graceNote = inTransit && c.graceDeadline() != null
                ? "Chưa cần hành động, chờ đến hết "
                + evidenceSupport.formatShortDate(c.graceDeadline()) + " (+1 ngày ân hạn)"
                : null;

        String providerLabel = buildProviderLabel(c);
        String contractInfo = buildContractInfo(snapshot, c);
        String ownerTeamAndSla = buildOwnerTeamAndSla(snapshot, c);
        List<EvidenceLayerRowDto> layers = buildEvidenceLayers(snapshot, c, order, evidenceRecords);

        AiExplainBlockDto explainAccountant = buildAccountantExplain(c, evidenceRecords);
        AiExplainBlockDto explainOwner = buildOwnerExplain(c, merchant, evidenceRecords);
        boolean isHousehold = merchant != null && "household".equalsIgnoreCase(merchant.businessType());
        String draftText = buildDraftText(c, evidenceRecords);
        String approvalDesc = buildApprovalDescription(c, isHousehold);

        return new OrderDetailResponse(
                c.orderId(),
                c.merchantId(),
                merchant != null ? merchant.tradeName() : c.merchantId(),
                c.channelOrderRef(),
                providerLabel,
                c.rootCauseCode().name(),
                c.rootCauseCode().nameVi(),
                c.priorityTier().name(),
                c.openExposureVnd(),
                inTransit,
                graceNote,
                c.approvalRequiredLevels(),
                c.affectsBooks(),
                c.affectsBooks(),
                contractInfo,
                ownerTeamAndSla,
                PiiMasker.BUYER_NAME_MASKED,
                PiiMasker.PHONE_MASKED,
                PiiMasker.ADDRESS_MASKED,
                PiiMasker.ACCOUNT_MASKED,
                layers,
                explainAccountant,
                explainOwner,
                draftText,
                approvalDesc,
                c.gmvVnd(),
                c.customerPayableVnd(),
                c.contractualNetVnd(),
                c.actualSettledVnd(),
                evidenceSupport.formatDate(c.expectedPayoutDate()),
                evidenceSupport.formatDate(c.graceDeadline()),
                c.isException(),
                evidenceRecords
        );
    }

    private List<EvidenceLayerRowDto> buildEvidenceLayers(
            Snapshot snapshot,
            ReconciliationCaseResult c,
            OrderRecord order,
            EvidenceRecordsDto ev) {
        List<EvidenceLayerRowDto> layers = new ArrayList<>();

        // Layer 1: Sales Order
        String payableStr = evidenceSupport.formatVnd(c.customerPayableVnd());
        String statusStr = order != null ? order.fulfillmentStatus() + " (" + c.channelCode() + ")" : c.channelCode();
        layers.add(new EvidenceLayerRowDto(
                "1. Đơn hàng",
                c.orderId(),
                payableStr,
                payableStr,
                statusStr,
                statusStr,
                "ok"
        ));

        // Layer 2: Payment Gateway or COD Shipment
        if (!c.shipmentIds().isEmpty()) {
            List<CodShipmentRecord> shipments = snapshot.codShipmentsByOrderId()
                    .getOrDefault(c.orderId(), List.of());
            List<String> layer2Ids = new ArrayList<>(c.paymentIds());
            layer2Ids.addAll(c.shipmentIds());
            String codIds = String.join(", ", layer2Ids);
            String expDate = c.expectedPayoutDate() != null
                    ? "Hạn đối soát: " + evidenceSupport.formatDate(c.expectedPayoutDate())
                    : "Đối soát COD";
            String actualCod = shipments.stream()
                    .map(s -> s.carrier() + " (" + s.remittanceStatus() + ")")
                    .findFirst()
                    .orElse("Đang kiểm tra COD");
            String status = c.rootCauseCode() == RootCauseCode.COD_NOT_REMITTED ? "danger" : "ok";
            layers.add(new EvidenceLayerRowDto(
                    "2. Vận đơn COD",
                    codIds,
                    expDate,
                    expDate,
                    actualCod,
                    actualCod,
                    status
            ));
        } else {
            String payIds = c.paymentIds().isEmpty() ? "Không có payment" : String.join(", ", c.paymentIds());
            long successCount = c.paymentIds().stream()
                    .map(id -> snapshot.paymentsById().get(id))
                    .filter(p -> p != null && p.isSuccessfulCaptureOrCodCollected())
                    .count();
            String expNet = c.contractualNetVnd() != null
                    ? "1 giao dịch (Net " + evidenceSupport.formatVnd(c.contractualNetVnd()) + ")"
                    : "1 giao dịch thành công";
            String actualPay = switch (c.rootCauseCode()) {
                case DUPLICATE_CAPTURE -> "Thu trùng " + successCount + " lần!";
                case FALSE_PAYMENT_SUCCESS -> "0 giao dịch thu tiền thực (OMS đóng)";
                default -> successCount + " giao dịch (" + c.providerCode() + ")";
            };
            String payStatus = (c.rootCauseCode() == RootCauseCode.DUPLICATE_CAPTURE
                    || c.rootCauseCode() == RootCauseCode.FALSE_PAYMENT_SUCCESS)
                    ? "danger"
                    : (c.rootCauseCode() == RootCauseCode.PROVIDER_HOLD ? "warning" : "ok");
            layers.add(new EvidenceLayerRowDto(
                    "2. Cổng thanh toán",
                    payIds,
                    expNet,
                    expNet,
                    actualPay,
                    actualPay,
                    payStatus
            ));
        }

        // Layer 3: Settlement & Bank Statement
        List<String> stlAndBnk = new ArrayList<>(c.settlementIds());
        stlAndBnk.addAll(c.bankStatementIds());
        String stlDocIds = stlAndBnk.isEmpty() ? "Chưa phát sinh STL/BNK" : String.join(", ", stlAndBnk);
        String expSettled = c.contractualNetVnd() != null
                ? evidenceSupport.formatVnd(c.contractualNetVnd()) + " về " + PiiMasker.ACCOUNT_MASKED
                : "Khớp sao kê về " + PiiMasker.ACCOUNT_MASKED;
        String actSettled = evidenceSupport.formatVnd(c.actualSettledVnd());
        String stlStatus = c.rootCauseCode() == RootCauseCode.IN_TRANSIT || c.rootCauseCode() == RootCauseCode.NONE
                ? "ok"
                : (c.openExposureVnd() != 0 ? "danger" : "ok");
        layers.add(new EvidenceLayerRowDto(
                "3. Bảng kê STL & Sao kê BNK",
                stlDocIds,
                expSettled,
                expSettled,
                actSettled,
                actSettled,
                stlStatus
        ));

        // Layer 4: AR Subledger, GL Journal & Ops Tickets
        ArSubledgerRecord ar = snapshot.arByOrderId().get(c.orderId());
        List<String> acctIds = new ArrayList<>();
        acctIds.addAll(ev.ticketIds());
        acctIds.addAll(ev.glJournalIds());
        if (ar != null && ev.glJournalIds().isEmpty()) {
            acctIds.add("AR-" + ar.orderId());
        }
        String acctDocIds = acctIds.isEmpty() ? "Chưa có chứng từ sổ" : String.join(", ", acctIds);
        String expectedAcct = c.affectsBooks()
                ? "Cập nhật sổ kế toán (" + c.rootCauseCode().nameVi() + ")"
                : "Khớp công nợ TK 131";
        String actualAcct = buildAccountingLayerActual(snapshot, c, ar);
        String acctStatus = c.affectsBooks() || c.openExposureVnd() != 0 ? "warning" : "ok";
        layers.add(new EvidenceLayerRowDto(
                "4. Phiếu & Sổ kế toán",
                acctDocIds,
                expectedAcct,
                c.affectsBooks() ? "Cập nhật lại sổ theo dõi" : "Khớp số tiền chờ thu",
                actualAcct,
                actualAcct,
                acctStatus
        ));

        return layers;
    }

    private String buildAccountingLayerActual(Snapshot snapshot, ReconciliationCaseResult c, ArSubledgerRecord ar) {
        List<OpsTicketRecord> tickets = snapshot.ticketsByOrderId().getOrDefault(c.orderId(), List.of());
        String ticketSuffix = tickets.isEmpty() ? ""
                : " • " + tickets.getFirst().ticketId()
                + " (yêu cầu " + evidenceSupport.formatVnd(tickets.getFirst().amountClaimedVnd()) + ")";
        if (ar == null) {
            return (c.affectsBooks() ? "Cần rà soát bút toán" : "Chưa ghi nhận công nợ") + ticketSuffix;
        }
        if (c.affectsBooks()) {
            return "Công nợ còn mở " + evidenceSupport.formatVnd(ar.openArVnd())
                    + ", phí đã ghi sổ " + evidenceSupport.formatVnd(ar.feeBookedVnd()) + ticketSuffix;
        }
        return "Công nợ còn mở: " + evidenceSupport.formatVnd(ar.openArVnd()) + ticketSuffix;
    }

    private String buildProviderLabel(ReconciliationCaseResult c) {
        String provider = c.providerCode() == null ? "" : c.providerCode().strip();
        String method = c.methodCode() == null ? "" : c.methodCode().strip();
        if (!provider.isEmpty() && !method.isEmpty()) {
            return provider + " (" + method + ")";
        }
        if (!provider.isEmpty()) {
            return provider;
        }
        return c.channelCode();
    }

    private String buildContractInfo(Snapshot snapshot, ReconciliationCaseResult c) {
        if (c.contractId() == null) {
            return "Kênh " + c.channelCode() + " (" + c.methodCode() + ") — không áp dụng hợp đồng payout cổng.";
        }
        ContractRecord ctr = snapshot.contractsById().get(c.contractId());
        if (ctr == null) {
            return c.contractId();
        }
        return ctr.contractId() + " (" + ctr.providerCode() + "/" + ctr.methodCode()
                + ", phí " + ctr.percentBps() + " bps + " + evidenceSupport.formatVnd(ctr.fixedFeeVnd())
                + ", SLA " + ctr.slaBusinessDays() + " ngày làm việc, giờ chốt " + ctr.cutoffHour() + "h).";
    }

    private String buildOwnerTeamAndSla(Snapshot snapshot, ReconciliationCaseResult c) {
        if (c.rootCauseCode() == RootCauseCode.IN_TRANSIT) {
            return "Trạng thái: Trong hạn quyết toán — Không tạo phiếu khiếu nại.";
        }
        List<OpsTicketRecord> tickets = snapshot.ticketsByOrderId().getOrDefault(c.orderId(), List.of());
        String ticketNote = tickets.isEmpty() ? ""
                : " • Phiếu: " + tickets.getFirst().ticketId()
                + " (khiếu nại " + evidenceSupport.formatVnd(tickets.getFirst().amountClaimedVnd()) + ")";
        String ownerTeam = localizeOwnerTeam(c.defaultOwner());
        return "Đội xử lý đề xuất: " + ownerTeam + " • Mức ưu tiên " + c.priorityTier().name() + ticketNote + ".";
    }

    private String localizeOwnerTeam(String defaultOwner) {
        if (defaultOwner == null || defaultOwner.isBlank()) {
            return "Kế toán / Tài chính";
        }
        return switch (defaultOwner) {
            case "payment_ops" -> "Vận hành thanh toán";
            case "merchant_finance" -> "Kế toán / Tài chính";
            case "carrier_ops" -> "Vận hành giao vận COD";
            case "bank_recon" -> "Đối soát ngân hàng";
            case "marketplace_ops" -> "Vận hành sàn TMĐT";
            case "store_ops" -> "Vận hành cửa hàng";
            default -> defaultOwner;
        };
    }

    private Long computeContractualFeeVnd(Snapshot snapshot, ReconciliationCaseResult c) {
        OrderRecord order = snapshot.ordersById().get(c.orderId());
        MerchantRecord merchant = snapshot.merchantsById().get(c.merchantId());
        List<PaymentRecord> payments = c.paymentIds().stream()
                .map(id -> snapshot.paymentsById().get(id))
                .filter(Objects::nonNull)
                .toList();
        if (order == null || payments.isEmpty() || payments.stream().anyMatch(p -> "CASH".equals(p.methodCode()))) {
            return null;
        }
        PaymentRecord primaryPayment = payments.stream()
                .filter(PaymentRecord::isSuccessfulCaptureOrCodCollected)
                .findFirst()
                .orElse(payments.getFirst());
        LocalDate txnDate = sandboxCalendar.resolveStartTime(order, primaryPayment)
                .withZoneSameInstant(JdbcValueHelper.VN_ZONE)
                .toLocalDate();
        List<ContractRecord> merchantContracts = snapshot.contractsById().values().stream()
                .filter(ct -> c.merchantId().equals(ct.merchantId()))
                .toList();
        if (feeCalculator.findEffectiveContracts(
                merchantContracts, primaryPayment.providerCode(), primaryPayment.methodCode(), txnDate).isEmpty()) {
            return null;
        }
        List<SettlementLineRecord> lines = evidenceSupport.resolveOrderSettlementLines(snapshot, c);
        SelectedContract selected = feeCalculator.selectContractAndCardRail(
                merchantContracts, order, primaryPayment, lines, txnDate);
        ContractualAmounts amounts = feeCalculator.calcContractualNet(order, merchant, primaryPayment, selected);
        return amounts.processingFeeVnd();
    }

    private Long computeFeeDiffVnd(
            Snapshot snapshot,
            ReconciliationCaseResult c,
            Long contractualFeeVnd,
            Long feeBookedVnd) {
        if (contractualFeeVnd == null) {
            return null;
        }
        List<SettlementLineRecord> lines = evidenceSupport.resolveOrderSettlementLines(snapshot, c);
        long lineFee = 0L;
        boolean hasActualFee = false;
        for (SettlementLineRecord sl : lines) {
            if ("payment_fee".equals(sl.lineType())) {
                lineFee += Math.abs(sl.amountVnd());
                hasActualFee = true;
            }
        }
        long actualFee = lineFee;
        if (!hasActualFee) {
            PaymentRecord primaryPayment = c.paymentIds().stream()
                    .map(id -> snapshot.paymentsById().get(id))
                    .filter(Objects::nonNull)
                    .filter(PaymentRecord::isSuccessfulCaptureOrCodCollected)
                    .findFirst()
                    .orElse(null);
            if (primaryPayment != null && primaryPayment.feeVnd() != null) {
                actualFee = Math.abs(primaryPayment.feeVnd());
                hasActualFee = true;
            }
        }
        if (hasActualFee && actualFee != contractualFeeVnd) {
            return actualFee - contractualFeeVnd;
        }
        if (feeBookedVnd != null) {
            return feeBookedVnd - contractualFeeVnd;
        }
        return hasActualFee ? 0L : null;
    }

    private Long computeGrossRefundVnd(Snapshot snapshot, ReconciliationCaseResult c) {
        Map<String, RefundRecord> uniqueRefunds = new LinkedHashMap<>();
        for (RefundRecord r : snapshot.refundsByOrderId().getOrDefault(c.orderId(), List.of())) {
            uniqueRefunds.put(r.refundId(), r);
        }
        for (String pid : c.paymentIds()) {
            for (RefundRecord r : snapshot.refundsByPaymentId().getOrDefault(pid, List.of())) {
                uniqueRefunds.put(r.refundId(), r);
            }
        }
        if (uniqueRefunds.isEmpty()) {
            return null;
        }
        return uniqueRefunds.values().stream()
                .mapToLong(r -> Math.abs(r.amountVnd()))
                .sum();
    }

    private List<Map<String, Object>> buildMaskedOpsTickets(Snapshot snapshot, String orderId) {
        List<OpsTicketRecord> tickets = snapshot.ticketsByOrderId().getOrDefault(orderId, List.of());
        List<Map<String, Object>> result = new ArrayList<>();
        for (OpsTicketRecord t : tickets) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("ticketId", t.ticketId());
            item.put("status", t.status());
            item.put("amountClaimedVnd", t.amountClaimedVnd());
            item.put("symptom", t.symptom() != null ? evidenceSupport.maskText(t.symptom()) : "");
            item.put("latestNote", t.latestNote() != null ? evidenceSupport.maskText(t.latestNote()) : "");
            result.add(item);
        }
        return result;
    }

    private AiExplainBlockDto buildAccountantExplain(ReconciliationCaseResult c, EvidenceRecordsDto ev) {
        String cause = evidenceSupport.maskText(c.findingSummary())
                + " Chứng từ: " + ev.maskedEvidenceSummary() + ".";
        String proposal = switch (c.rootCauseCode()) {
            case IN_TRANSIT -> "KHÔNG khiếu nại, KHÔNG ghi nhận thất thoát. Theo dõi đến hết ngày "
                    + evidenceSupport.formatDate(c.graceDeadline()) + ".";
            case NONE -> "Đơn đã khớp hoàn toàn, không cần thao tác bổ sung.";
            default -> c.approvalRequiredLevels() == 2
                    ? "Trình duyệt 2 cấp (Maker-Checker khác tên) để xử lý "
                    + evidenceSupport.formatVnd(c.openExposureVnd(), true)
                    + (c.affectsBooks() ? " và cập nhật bút toán sổ kế toán." : ".")
                    : "Tạo đề xuất duyệt 1 cấp đối soát/truy thu "
                    + evidenceSupport.formatVnd(c.openExposureVnd(), true) + ".";
        };
        return new AiExplainBlockDto(cause, proposal);
    }

    private AiExplainBlockDto buildOwnerExplain(
            ReconciliationCaseResult c,
            MerchantRecord merchant,
            EvidenceRecordsDto ev) {
        boolean isHousehold = merchant != null && "household".equalsIgnoreCase(merchant.businessType());
        String cause = switch (c.rootCauseCode()) {
            case DUPLICATE_CAPTURE -> "Khách hàng " + ev.buyerNameMasked()
                    + " bị trừ tiền nhiều lần cho đơn " + c.orderId()
                    + " (dư " + evidenceSupport.formatVnd(Math.abs(c.openExposureVnd())) + ").";
            case COD_NOT_REMITTED -> "Đơn giao thu hộ COD qua " + c.providerCode()
                    + " đã quá hạn trả tiền, chưa nhận được " + evidenceSupport.formatVnd(c.openExposureVnd()) + ".";
            case IN_TRANSIT -> "Tiền đơn " + c.orderId() + " đang về đúng lịch (hạn ân hạn "
                    + evidenceSupport.formatDate(c.graceDeadline()) + ").";
            default -> "Đơn " + c.orderId() + ": " + c.rootCauseCode().nameVi()
                    + (c.openExposureVnd() == 0
                            ? " (tiền thực nhận đã đủ, chỉ cần rà soát sổ)."
                            : " (chênh lệch " + evidenceSupport.formatVnd(c.openExposureVnd(), true) + ").");
        };
        String proposal = switch (c.rootCauseCode()) {
            case IN_TRANSIT -> "Chưa cần khiếu nại hay nhắn đòi bên vận chuyển — chỉ cần chờ đến hết "
                    + evidenceSupport.formatDate(c.graceDeadline()) + ".";
            case NONE -> "Không cần thao tác.";
            default -> c.approvalRequiredLevels() == 2
                    ? (isHousehold
                            ? "Cần 2 người xác nhận (Chủ hộ & Đồng chủ hộ / Kế toán dịch vụ) trước khi lưu đề xuất."
                            : "Cần 2 người xác nhận (Chủ shop & Kế toán) trước khi lưu đề xuất.")
                    : "Xác nhận tạo đề xuất xử lý (chỉ cần 1 người duyệt).";
        };
        return new AiExplainBlockDto(cause, proposal);
    }

    private String buildDraftText(ReconciliationCaseResult c, EvidenceRecordsDto ev) {
        if (c.rootCauseCode() == RootCauseCode.IN_TRANSIT || c.rootCauseCode() == RootCauseCode.NONE) {
            return "Không có bản nháp khiếu nại (Khóa theo quy tắc chống báo động giả IN_TRANSIT / NONE).";
        }
        String prefix = c.affectsBooks() && c.openExposureVnd() == 0 ? "[DRAFT ĐIỀU CHỈNH SỔ]" : "[DRAFT ĐỀ XUẤT]";
        return evidenceSupport.maskText(
                prefix + " Đơn " + c.orderId() + " (" + c.providerCode() + " / " + c.rootCauseCode().name() + "). "
                        + "Chứng từ: " + ev.maskedEvidenceSummary() + ". "
                        + "Khách: " + ev.buyerNameMasked() + " • Phơi nhiễm: "
                        + evidenceSupport.formatVnd(c.openExposureVnd(), true)
                        + " • STK đối chiếu: " + ev.accountMasked() + ".");
    }

    private String buildApprovalDescription(ReconciliationCaseResult c, boolean isHousehold) {
        if (c.rootCauseCode() == RootCauseCode.IN_TRANSIT) {
            return "Đơn đang trong hạn (IN_TRANSIT) — khóa hoàn toàn khung duyệt và nút tạo ticket.";
        }
        if (c.rootCauseCode() == RootCauseCode.NONE) {
            return "Đơn đã khớp hoàn toàn — không cho phép tạo đề xuất.";
        }
        if (c.approvalRequiredLevels() == 2) {
            String roleText = isHousehold
                    ? "Chủ hộ & Đồng chủ hộ / Kế toán dịch vụ"
                    : "Chủ shop & Kế toán";
            return "Xác nhận đề xuất cho " + c.orderId()
                    + " (bắt buộc 2 người duyệt khác nhau — " + roleText
                    + " — do > 1.000.000đ hoặc có điều chỉnh sổ sách).";
        }
        return "Xác nhận đề xuất cho " + c.orderId() + " (≤ 1.000.000đ và không sửa sổ → duyệt 1 cấp).";
    }
}
