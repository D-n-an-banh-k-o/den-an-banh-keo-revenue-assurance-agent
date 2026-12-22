package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.CodShipmentRecord;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OpsTicketRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SlaPolicyRecord;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.ContractualAmounts;
import com.dabk.revenueassurance.engine.ContractFeeCalculator.SelectedContract;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedPayment;
import com.dabk.revenueassurance.engine.SandboxCalendar.PayoutSchedule;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Evidence-based classifier covering all 22 root_causes.csv codes following RULE-01..RULE-05.
 * Zero hardcoding by order_id, description wording, or row order.
 */
@Component
public class RootCauseClassifier {

    public record ClassificationOutput(
            RootCauseCode rootCauseCode,
            Long contractualNetVnd,
            long actualSettledVnd,
            long openExposureVnd,
            LocalDate expectedPayoutDate,
            LocalDate graceDeadline,
            boolean inTransit,
            boolean overdue,
            boolean railAssumedDomestic,
            boolean affectsBooks,
            int approvalRequiredLevels,
            String contractId,
            String providerCode,
            String methodCode,
            String findingSummary
    ) {
    }

    private final ContractFeeCalculator feeCalculator;
    private final SandboxCalendar sandboxCalendar;

    public RootCauseClassifier(ContractFeeCalculator feeCalculator, SandboxCalendar sandboxCalendar) {
        this.feeCalculator = feeCalculator;
        this.sandboxCalendar = sandboxCalendar;
    }

    public ClassificationOutput classify(
            OrderRecord order,
            MerchantRecord merchant,
            List<ResolvedPayment> resolvedPayments,
            List<SettlementLineRecord> orderSettlementLines,
            Set<String> bankConfirmedSettlementIds,
            List<RefundRecord> orderRefunds,
            List<CodShipmentRecord> orderCodShipments,
            List<BankStatementRecord> orderChargebacks,
            BankStatementRecord matchedUnmatchedTransfer,
            ArSubledgerRecord ar,
            List<OpsTicketRecord> orderTickets,
            List<ContractRecord> merchantContracts,
            Map<String, SlaPolicyRecord> slaByKey,
            Long cashShortageVnd,
            boolean isMisallocatedSourceOrder) {

        List<PaymentRecord> allPayments = resolvedPayments.stream().map(ResolvedPayment::payment).toList();
        boolean hasMappingMismatch = resolvedPayments.stream().anyMatch(ResolvedPayment::mappingMismatch);

        // Guard Clause #3 (Issue #10 / RULE-04): CASH bypasses contract lookup & payout SLA
        boolean isCashOrder = allPayments.stream().anyMatch(p -> "CASH".equals(p.methodCode()));
        if (isCashOrder) {
            return classifyCashOrder(order, allPayments, cashShortageVnd);
        }

        // Check settled lines strictly confirmed in bank_statement via composite key (merchant_id, end_to_end_id)
        List<SettlementLineRecord> settledLines = orderSettlementLines.stream()
                .filter(sl -> bankConfirmedSettlementIds.contains(sl.settlementId()))
                .toList();
        long actualSettledWithoutChargeback = settledLines.stream().mapToLong(SettlementLineRecord::amountVnd).sum();
        long chargebackAmountSum = orderChargebacks.stream().mapToLong(BankStatementRecord::amountVnd).sum(); // negative
        long actualSettledNet = actualSettledWithoutChargeback + chargebackAmountSum;

        List<PaymentRecord> validPayments = allPayments.stream()
                .filter(PaymentRecord::isSuccessfulCaptureOrCodCollected)
                .toList();

        // Check FALSE_PAYMENT_SUCCESS / ORDER_MAPPING_ERROR / PARTIAL / TRANSFER / HELD / IN_TRANSIT
        if (validPayments.isEmpty()) {
            return classifyWithoutSuccessfulCapture(
                    order, merchant, allPayments, matchedUnmatchedTransfer, ar,
                    merchantContracts, slaByKey, actualSettledNet, isMisallocatedSourceOrder);
        }

        PaymentRecord primaryPayment = validPayments.getFirst();
        LocalDate txnDate = sandboxCalendar.resolveStartTime(order, primaryPayment)
                .withZoneSameInstant(JdbcValueHelper.VN_ZONE)
                .toLocalDate();
        SelectedContract selected = feeCalculator.selectContractAndCardRail(
                merchantContracts, order, primaryPayment, orderSettlementLines, txnDate);
        ContractualAmounts amounts = feeCalculator.calcContractualNet(order, merchant, primaryPayment, selected);
        SlaPolicyRecord sla = slaByKey.get(primaryPayment.providerCode() + "::" + primaryPayment.methodCode());
        PayoutSchedule schedule = sandboxCalendar.calcExpectedPayoutDate(order, primaryPayment, selected.contract(), sla);

        long contractualNet1Tx = amounts.exposureNetBasisVnd();
        boolean hasCompletedRefund = orderRefunds.stream().anyMatch(r -> "completed".equals(r.status()))
                || settledLines.stream().anyMatch(sl -> "refund".equals(sl.lineType()));

        // P1 (#1): DUPLICATE_CAPTURE — aggregate ALL success payments (never stop at validPayments[0])
        if (validPayments.size() >= 2) {
            long exposure = contractualNet1Tx - actualSettledNet; // < 0 (excess)
            return buildResult(
                    RootCauseCode.DUPLICATE_CAPTURE, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, true,
                    "Thu trùng " + validPayments.size() + " giao dịch thành công; chênh lệch=" + exposure + " VND.");
        }

        // P1 (#2): CANCEL_NOT_REFUNDED — cancelled order with collected money and no refund
        if ("cancelled".equals(order.fulfillmentStatus()) && !hasCompletedRefund && actualSettledNet > 0) {
            long exposure = -actualSettledNet;
            return buildResult(
                    RootCauseCode.CANCEL_NOT_REFUNDED, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, true,
                    "Đơn đã hủy nhưng đã thu tiền và chưa có giao dịch hoàn khách.");
        }

        // P2 (#3): CHARGEBACK — card dispute debit on bank_statement
        if (!orderChargebacks.isEmpty()) {
            long exposure = contractualNet1Tx - actualSettledNet;
            return buildResult(
                    RootCauseCode.CHARGEBACK, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, true,
                    "Bị ghi nợ tranh chấp thẻ trên sao kê (" + chargebackAmountSum + " VND).");
        }

        // Check money not yet settled (settledLines empty -> IN_TRANSIT vs COD_NOT_REMITTED vs SETTLEMENT_LATE)
        if (settledLines.isEmpty()) {
            if (schedule.inTransit()) {
                return buildResult(
                        RootCauseCode.IN_TRANSIT, amounts.contractualNetVnd(), 0L, 0L,
                        schedule, selected, primaryPayment, false,
                        "Chưa cần hành động, chờ đến hết ngày " + schedule.graceDeadline() + " (+1 ngày ân hạn).");
            }
            if ("COD".equals(primaryPayment.methodCode())) {
                long codExposure = computeCodExposure(orderCodShipments, contractualNet1Tx);
                return buildResult(
                        RootCauseCode.COD_NOT_REMITTED, contractualNet1Tx, 0L, codExposure,
                        schedule, selected, primaryPayment, false,
                        "COD đã thu hộ nhưng quá hạn nộp về (dự kiến=" + schedule.expectedPayoutDate() + ").");
            }
            return buildResult(
                    RootCauseCode.SETTLEMENT_LATE, contractualNet1Tx, 0L, contractualNet1Tx,
                    schedule, selected, primaryPayment, false,
                    "Giao dịch đã quá hạn quyết toán (+1 ngày ân hạn=" + schedule.graceDeadline() + ") nhưng chưa có payout.");
        }

        // Settled cases: check P2 money-at-risk differences first, then P3 accounting/allocation
        long actualFee = sumAbsByType(settledLines, "payment_fee");
        long actualCommission = sumAbsByType(settledLines, "commission");
        long actualWithholding = sumAbsByType(settledLines, "withholding");
        long actualPenalty = sumAbsByType(settledLines, "penalty");
        long actualSaleAndSub = sumByType(settledLines, "sale") + sumByType(settledLines, "platform_subsidy");

        // P2: PAYOUT_NETTING — penalty deducted even though delivered <= promise_deliver_by
        if (actualPenalty > 0
                && order.deliveredAt() != null
                && order.promiseDeliverBy() != null
                && !order.deliveredAt().isAfter(order.promiseDeliverBy())) {
            return buildResult(
                    RootCauseCode.PAYOUT_NETTING, contractualNet1Tx, actualSettledNet, actualPenalty,
                    schedule, selected, primaryPayment, false,
                    "Bị phạt payout " + actualPenalty + " VND dù giao đúng hạn cam kết.");
        }

        // P2: FEE_OVERCHARGE — actual charged fee exceeds effective contract fee
        if (actualFee > amounts.processingFeeVnd()) {
            long exposure = actualFee - amounts.processingFeeVnd();
            return buildResult(
                    RootCauseCode.FEE_OVERCHARGE, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, false,
                    "Phí thực thu (" + actualFee + ") cao hơn hợp đồng (" + amounts.processingFeeVnd() + ").");
        }

        // P2: SHIPPING_OMITTED — direct channel buyer paid shipping, but settlement omitted customer shipping
        if (order.shippingCustomerVnd() > 0
                && ("WEB".equals(order.channelCode()) || "POS".equals(order.channelCode()))
                && actualSaleAndSub < order.customerPayableVnd()
                && (order.customerPayableVnd() - actualSaleAndSub) == order.shippingCustomerVnd()) {
            long exposure = order.shippingCustomerVnd();
            return buildResult(
                    RootCauseCode.SHIPPING_OMITTED, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, false,
                    "Payout thiếu phí vận chuyển khách đã trả (" + exposure + " VND).");
        }

        // P3: ORDER_MAPPING_ERROR (Khóa nối #4)
        if (hasMappingMismatch) {
            return buildResult(
                    RootCauseCode.ORDER_MAPPING_ERROR, contractualNet1Tx, actualSettledNet, 0L,
                    schedule, selected, primaryPayment, true,
                    "OMS gắn nhầm mã đơn trên giao dịch cổng; đã ánh xạ đúng theo mã đơn kênh.");
        }

        // P3: REFUND_NOT_SYNCED — gateway refunded & deducted payout, but GL/AR still records revenue 511
        if (hasCompletedRefund && ar != null && (ar.revenue511Vnd() > 0 || ar.vatAmountVnd() > 0)) {
            return buildResult(
                    RootCauseCode.REFUND_NOT_SYNCED, contractualNet1Tx, actualSettledNet, 0L,
                    schedule, selected, primaryPayment, true,
                    "Cổng đã hoàn tiền và trừ payout nhưng sổ sách chưa đảo doanh thu 511/VAT 3331.");
        }

        // P3: Bookkeeping accrual gaps against AR subledger (exposure = 0, is_exception = 1)
        if (ar != null) {
            if (amounts.processingFeeVnd() > 0 && actualFee == amounts.processingFeeVnd()) {
                if (ar.feeBookedVnd() > 0 && ar.feeBookedVnd() != amounts.processingFeeVnd()) {
                    return buildResult(
                            RootCauseCode.STALE_FEE_SCHEDULE, contractualNet1Tx, actualSettledNet, 0L,
                            schedule, selected, primaryPayment, true,
                            "Payout đúng biểu phí mới (" + amounts.processingFeeVnd()
                                    + "), sổ nội bộ vẫn tính biểu phí cũ (" + ar.feeBookedVnd() + ").");
                }
                if (ar.feeBookedVnd() == 0 && ar.openArVnd() > 0) {
                    return buildResult(
                            RootCauseCode.FEE_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                            schedule, selected, primaryPayment, true,
                            "Tiền net đã về đúng nhưng sổ chưa hạch toán phí cổng (" + amounts.processingFeeVnd() + ").");
                }
            }
            if (actualCommission > 0 && ar.commissionBookedVnd() == 0) {
                return buildResult(
                        RootCauseCode.COMMISSION_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout đã trừ hoa hồng (" + actualCommission + ") nhưng sổ chưa ghi TK 6422.");
            }
            if (actualWithholding > 0 && ar.withholdingBookedVnd() == 0) {
                return buildResult(
                        RootCauseCode.WITHHOLDING_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout đã trừ khoản khấu trừ giả lập (" + actualWithholding + ") nhưng sổ chưa ghi TK 811.");
            }
            if (order.discountPlatformVnd() > 0 && ar.liability3387Vnd() > 0) {
                return buildResult(
                        RootCauseCode.PLATFORM_SUBSIDY_MISSING, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout có trợ giá sàn (" + order.discountPlatformVnd() + ") nhưng đang treo thừa trên TK 3387.");
            }
        }

        // P4: NONE — completely reconciled
        return buildResult(
                RootCauseCode.NONE, contractualNet1Tx, actualSettledNet, 0L,
                schedule, selected, primaryPayment, false,
                "Đơn, phí hợp đồng, payout, sao kê và sổ kế toán đã khớp hoàn toàn.");
    }

    private ClassificationOutput classifyCashOrder(
            OrderRecord order,
            List<PaymentRecord> allPayments,
            Long cashShortageVnd) {
        PaymentRecord cashPay = allPayments.getFirst();
        if (cashShortageVnd != null && cashShortageVnd > 0) {
            boolean affectsBooks = false;
            int levels = cashShortageVnd > 1_000_000L ? 2 : 1;
            return new ClassificationOutput(
                    RootCauseCode.CASH_DRAWER_SHORT,
                    order.customerPayableVnd(),
                    order.customerPayableVnd() - cashShortageVnd,
                    cashShortageVnd,
                    null, null, false, false, false, affectsBooks, levels,
                    null, cashPay.providerCode(), cashPay.methodCode(),
                    "Kiểm quỹ tiền mặt cuối ca thiếu " + cashShortageVnd + " VND (RULE-04)."
            );
        }
        return new ClassificationOutput(
                RootCauseCode.NONE,
                order.customerPayableVnd(),
                order.customerPayableVnd(),
                0L,
                null, null, false, false, false, false, 0,
                null, cashPay.providerCode(), cashPay.methodCode(),
                "Đơn tiền mặt khớp kiểm quỹ (miễn kiểm tra SLA payout)."
        );
    }

    private ClassificationOutput classifyWithoutSuccessfulCapture(
            OrderRecord order,
            MerchantRecord merchant,
            List<PaymentRecord> allPayments,
            BankStatementRecord matchedUnmatchedTransfer,
            ArSubledgerRecord ar,
            List<ContractRecord> merchantContracts,
            Map<String, SlaPolicyRecord> slaByKey,
            long actualSettledNet,
            boolean isMisallocatedSourceOrder) {

        if (allPayments.isEmpty()) {
            if (isMisallocatedSourceOrder) {
                return new ClassificationOutput(
                        RootCauseCode.ORDER_MAPPING_ERROR,
                        order.customerPayableVnd(), actualSettledNet, 0L,
                        null, null, false, true, false, true, 2,
                        null, order.channelCode(), "UNKNOWN",
                        "Đơn bị gắn nhầm giao dịch thanh toán trên OMS (đã chuyển giao dịch sang đơn đúng theo mã đơn kênh); cần điều chỉnh phân bổ sổ sách."
                );
            }
            // No payment in gateway while OMS/books closed as paid
            boolean booksClosed = "paid".equals(order.omsPaymentStatus())
                    || (ar != null && ar.bankBookedVnd() > 0);
            if (booksClosed) {
                return new ClassificationOutput(
                        RootCauseCode.FALSE_PAYMENT_SUCCESS,
                        order.customerPayableVnd(), actualSettledNet, order.customerPayableVnd(),
                        null, null, false, true, false, true, 2,
                        null, order.channelCode(), "UNKNOWN",
                        "OMS & sổ kế toán đã chốt thu nhưng không có giao dịch cổng & sao kê."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.NONE, null, 0L, 0L, null, null,
                    false, false, false, false, 0,
                    null, order.channelCode(), "NONE",
                    "Đơn chưa phát sinh thanh toán."
            );
        }

        PaymentRecord p = allPayments.getFirst();
        LocalDate txnDate = sandboxCalendar.resolveStartTime(order, p)
                .withZoneSameInstant(JdbcValueHelper.VN_ZONE)
                .toLocalDate();
        SelectedContract selected = feeCalculator.selectContractAndCardRail(
                merchantContracts, order, p, List.of(), txnDate);

        if ("failed".equals(p.status())) {
            return new ClassificationOutput(
                    RootCauseCode.FALSE_PAYMENT_SUCCESS,
                    null, 0L, order.customerPayableVnd(),
                    null, null, false, true, false, true, 2,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Cổng thanh toán báo thất bại nhưng OMS/sổ đã ghi nhận thanh toán."
            );
        }

        if ("partial".equals(p.status())) {
            ContractualAmounts partialAmounts = feeCalculator.calcContractualNet(order, merchant, p, selected);
            long shortage = order.customerPayableVnd() - p.amountVnd();
            int levels = shortage > 1_000_000L ? 2 : 1;
            return new ClassificationOutput(
                    RootCauseCode.PARTIAL_PAYMENT,
                    partialAmounts.exposureNetBasisVnd(), actualSettledNet, shortage,
                    null, null, false, true, false, false, levels,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Khách thanh toán thiếu: đã thu " + p.amountVnd() + " / " + order.customerPayableVnd() + " VND."
            );
        }

        if ("pending".equals(p.status()) && "TRANSFER".equals(p.methodCode())) {
            if (matchedUnmatchedTransfer != null) {
                return new ClassificationOutput(
                        RootCauseCode.TRANSFER_UNMATCHED,
                        order.customerPayableVnd(), matchedUnmatchedTransfer.amountVnd(), 0L,
                        null, null, false, false, false, true, 2,
                        selected.contract().contractId(), p.providerCode(), p.methodCode(),
                        "Tiền đã vào sao kê (" + matchedUnmatchedTransfer.statementLineId()
                                + ") nhưng thiếu mã đơn; khớp theo số tiền & ngày."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.TRANSFER_UNMATCHED,
                    order.customerPayableVnd(), 0L, 0L,
                    null, null, false, false, false, true, 2,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Đơn chuyển khoản chờ đối ứng sao kê ngân hàng."
            );
        }

        if ("held".equals(p.status())) {
            // Use internal schedule from initiated_at to check whether hold exceeded grace + 1
            LocalDate baseDate = sandboxCalendar.computeBaseDate(p.initiatedAt(), selected.contract().cutoffHour());
            LocalDate internalExpected = sandboxCalendar.addBusinessDays(baseDate, selected.contract().slaBusinessDays());
            SlaPolicyRecord sla = slaByKey.get(p.providerCode() + "::" + p.methodCode());
            int graceDays = sla != null ? sla.graceBusinessDays() : SandboxCalendar.DEFAULT_GRACE_BUSINESS_DAYS;
            LocalDate internalGrace = sandboxCalendar.addBusinessDays(internalExpected, graceDays);

            ContractualAmounts amounts = feeCalculator.calcContractualNet(order, merchant, p, selected);
            long heldNet = amounts.exposureNetBasisVnd();

            if (SandboxCalendar.AS_OF_DATE.isAfter(internalGrace)) {
                int levels = heldNet > 1_000_000L ? 2 : 1;
                return new ClassificationOutput(
                        RootCauseCode.PROVIDER_HOLD,
                        null, 0L, heldNet,
                        null, internalGrace, false, true, selected.railAssumedDomestic(), false, levels,
                        selected.contract().contractId(), p.providerCode(), p.methodCode(),
                        "Giao dịch bị nhà cung cấp giữ tiền (hold) và đã quá ân hạn (" + internalGrace + ")."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.IN_TRANSIT,
                    null, 0L, 0L,
                    internalExpected, internalGrace, true, false, false, false, 0,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Chưa cần hành động, chờ đến hết ngày " + internalGrace + " (+1 ngày ân hạn)."
            );
        }

        // Pending COD (not yet collected by carrier) -> IN_TRANSIT
        return new ClassificationOutput(
                RootCauseCode.IN_TRANSIT,
                null, 0L, 0L,
                null, null, true, false, false, false, 0,
                selected.contract().contractId(), p.providerCode(), p.methodCode(),
                "Đơn COD đang vận chuyển / chờ đối soát trong hạn."
        );
    }

    private long computeCodExposure(List<CodShipmentRecord> shipments, long contractualNet1Tx) {
        if (shipments == null || shipments.isEmpty()) {
            return contractualNet1Tx;
        }
        CodShipmentRecord s = shipments.getFirst();
        return s.codAmountVnd() - s.carrierFeeVnd();
    }

    private ClassificationOutput buildResult(
            RootCauseCode code,
            Long contractualNetVnd,
            long actualSettledVnd,
            long openExposureVnd,
            PayoutSchedule schedule,
            SelectedContract selected,
            PaymentRecord payment,
            boolean affectsBooks,
            String summary) {

        int approvalLevels = 0;
        if (code.isException()) {
            boolean requiresDual = Math.abs(openExposureVnd) > 1_000_000L
                    || affectsBooks
                    || code.defaultAffectsBooks();
            approvalLevels = requiresDual ? 2 : 1;
            affectsBooks = affectsBooks || code.defaultAffectsBooks();
        }

        return new ClassificationOutput(
                code,
                contractualNetVnd,
                actualSettledVnd,
                openExposureVnd,
                schedule != null ? schedule.expectedPayoutDate() : null,
                schedule != null ? schedule.graceDeadline() : null,
                schedule != null && schedule.inTransit() && code == RootCauseCode.IN_TRANSIT,
                schedule != null && schedule.overdue() && code != RootCauseCode.NONE,
                selected != null && selected.railAssumedDomestic(),
                affectsBooks,
                approvalLevels,
                selected != null ? selected.contract().contractId() : null,
                payment.providerCode(),
                payment.methodCode(),
                summary
        );
    }

    private long sumByType(List<SettlementLineRecord> lines, String lineType) {
        return lines.stream()
                .filter(l -> lineType.equals(l.lineType()))
                .mapToLong(SettlementLineRecord::amountVnd)
                .sum();
    }

    private long sumAbsByType(List<SettlementLineRecord> lines, String lineType) {
        return lines.stream()
                .filter(l -> lineType.equals(l.lineType()))
                .mapToLong(l -> Math.abs(l.amountVnd()))
                .sum();
    }
}
