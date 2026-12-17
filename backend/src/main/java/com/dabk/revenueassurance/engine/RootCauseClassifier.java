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
                    "Thu trung " + validPayments.size() + " giao dich thanh cong; exposure=" + exposure + " VND.");
        }

        // P1 (#2): CANCEL_NOT_REFUNDED — cancelled order with collected money and no refund
        if ("cancelled".equals(order.fulfillmentStatus()) && !hasCompletedRefund && actualSettledNet > 0) {
            long exposure = -actualSettledNet;
            return buildResult(
                    RootCauseCode.CANCEL_NOT_REFUNDED, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, true,
                    "Don da huy nhung da thu tien va chua co giao dich hoan khach.");
        }

        // P2 (#3): CHARGEBACK — card dispute debit on bank_statement
        if (!orderChargebacks.isEmpty()) {
            long exposure = contractualNet1Tx - actualSettledNet;
            return buildResult(
                    RootCauseCode.CHARGEBACK, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, true,
                    "Bi ghi no tranh chap the tren sao ke (" + chargebackAmountSum + " VND).");
        }

        // Check money not yet settled (settledLines empty -> IN_TRANSIT vs COD_NOT_REMITTED vs SETTLEMENT_LATE)
        if (settledLines.isEmpty()) {
            if (schedule.inTransit()) {
                return buildResult(
                        RootCauseCode.IN_TRANSIT, amounts.contractualNetVnd(), 0L, 0L,
                        schedule, selected, primaryPayment, false,
                        "Chua can hanh dong, cho den het ngay " + schedule.graceDeadline() + " (+1 ngay an han).");
            }
            if ("COD".equals(primaryPayment.methodCode())) {
                long codExposure = computeCodExposure(orderCodShipments, contractualNet1Tx);
                return buildResult(
                        RootCauseCode.COD_NOT_REMITTED, contractualNet1Tx, 0L, codExposure,
                        schedule, selected, primaryPayment, false,
                        "COD da thu ho nhung qua han nop ve (expected=" + schedule.expectedPayoutDate() + ").");
            }
            return buildResult(
                    RootCauseCode.SETTLEMENT_LATE, contractualNet1Tx, 0L, contractualNet1Tx,
                    schedule, selected, primaryPayment, false,
                    "Giao dich da qua han quyet toan (+1 grace=" + schedule.graceDeadline() + ") nhung chua co payout.");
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
                    "Bi phat payout " + actualPenalty + " VND du giao dung han cam ket.");
        }

        // P2: FEE_OVERCHARGE — actual charged fee exceeds effective contract fee
        if (actualFee > amounts.processingFeeVnd()) {
            long exposure = actualFee - amounts.processingFeeVnd();
            return buildResult(
                    RootCauseCode.FEE_OVERCHARGE, contractualNet1Tx, actualSettledNet, exposure,
                    schedule, selected, primaryPayment, false,
                    "Phi thuc thu (" + actualFee + ") cao hon hop dong (" + amounts.processingFeeVnd() + ").");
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
                    "Payout thieu phi ship khach da tra (" + exposure + " VND).");
        }

        // P3: ORDER_MAPPING_ERROR (Khóa nối #4)
        if (hasMappingMismatch) {
            return buildResult(
                    RootCauseCode.ORDER_MAPPING_ERROR, contractualNet1Tx, actualSettledNet, 0L,
                    schedule, selected, primaryPayment, true,
                    "OMS gan nham order_id tren payment; da anh xa dung theo provider_order_ref.");
        }

        // P3: REFUND_NOT_SYNCED — gateway refunded & deducted payout, but GL/AR still records revenue 511
        if (hasCompletedRefund && ar != null && (ar.revenue511Vnd() > 0 || ar.vatAmountVnd() > 0)) {
            return buildResult(
                    RootCauseCode.REFUND_NOT_SYNCED, contractualNet1Tx, actualSettledNet, 0L,
                    schedule, selected, primaryPayment, true,
                    "Cong da hoan tien va tru payout nhung so sach chua dao doanh thu 511/VAT 3331.");
        }

        // P3: Bookkeeping accrual gaps against AR subledger (exposure = 0, is_exception = 1)
        if (ar != null) {
            if (amounts.processingFeeVnd() > 0 && actualFee == amounts.processingFeeVnd()) {
                if (ar.feeBookedVnd() > 0 && ar.feeBookedVnd() != amounts.processingFeeVnd()) {
                    return buildResult(
                            RootCauseCode.STALE_FEE_SCHEDULE, contractualNet1Tx, actualSettledNet, 0L,
                            schedule, selected, primaryPayment, true,
                            "Payout dung bieu moi (" + amounts.processingFeeVnd()
                                    + "), so noi bo van tinh bieu cu (" + ar.feeBookedVnd() + ").");
                }
                if (ar.feeBookedVnd() == 0 && ar.openArVnd() > 0) {
                    return buildResult(
                            RootCauseCode.FEE_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                            schedule, selected, primaryPayment, true,
                            "Tien net da ve dung nhung so chua hach toan phi cong (" + amounts.processingFeeVnd() + ").");
                }
            }
            if (actualCommission > 0 && ar.commissionBookedVnd() == 0) {
                return buildResult(
                        RootCauseCode.COMMISSION_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout da tru hoa hong (" + actualCommission + ") nhung so chua ghi 6422.");
            }
            if (actualWithholding > 0 && ar.withholdingBookedVnd() == 0) {
                return buildResult(
                        RootCauseCode.WITHHOLDING_NOT_ACCRUED, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout da tru khoan khau tru gia lap (" + actualWithholding + ") nhung so chua ghi 811.");
            }
            if (order.discountPlatformVnd() > 0 && ar.liability3387Vnd() > 0) {
                return buildResult(
                        RootCauseCode.PLATFORM_SUBSIDY_MISSING, contractualNet1Tx, actualSettledNet, 0L,
                        schedule, selected, primaryPayment, true,
                        "Payout co tro gia san (" + order.discountPlatformVnd() + ") nhung dang treo thua tren TK 3387.");
            }
        }

        // P4: NONE — completely reconciled
        return buildResult(
                RootCauseCode.NONE, contractualNet1Tx, actualSettledNet, 0L,
                schedule, selected, primaryPayment, false,
                "Don, phi hop dong, payout, sao ke va so ke toan da khop hoan toan.");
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
                    "Kiem quy tien mat cuoi ca thieu " + cashShortageVnd + " VND (RULE-04)."
            );
        }
        return new ClassificationOutput(
                RootCauseCode.NONE,
                order.customerPayableVnd(),
                order.customerPayableVnd(),
                0L,
                null, null, false, false, false, false, 0,
                null, cashPay.providerCode(), cashPay.methodCode(),
                "Don tien mat khop kiem quy (bypass SLA payout)."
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
                        "Don bi gan nham payment tren OMS (da chuyen payment sang don dung theo provider_order_ref); can dieu chinh phan bo so sach."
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
                        "OMS & so ke toan da chot thu nhung khong co giao dich cong & sao ke."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.NONE, null, 0L, 0L, null, null,
                    false, false, false, false, 0,
                    null, order.channelCode(), "NONE",
                    "Don chua phat sinh thanh toan."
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
                    "Cong thanh toan bao failed nhung OMS/so da ghi nhan thanh toan."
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
                    "Khach thanh toan thieu: da thu " + p.amountVnd() + " / " + order.customerPayableVnd() + " VND."
            );
        }

        if ("pending".equals(p.status()) && "TRANSFER".equals(p.methodCode())) {
            if (matchedUnmatchedTransfer != null) {
                return new ClassificationOutput(
                        RootCauseCode.TRANSFER_UNMATCHED,
                        order.customerPayableVnd(), matchedUnmatchedTransfer.amountVnd(), 0L,
                        null, null, false, false, false, true, 2,
                        selected.contract().contractId(), p.providerCode(), p.methodCode(),
                        "Tien da vao sao ke (" + matchedUnmatchedTransfer.statementLineId()
                                + ") nhung thieu ma don; khop theo so tien & ngay."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.TRANSFER_UNMATCHED,
                    order.customerPayableVnd(), 0L, 0L,
                    null, null, false, false, false, true, 2,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Don chuyen khoan cho doi ung sao ke ngan hang."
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
                        "Giao dich bi nha cung cap giu tien (hold) va da qua an han (" + internalGrace + ")."
                );
            }
            return new ClassificationOutput(
                    RootCauseCode.IN_TRANSIT,
                    null, 0L, 0L,
                    internalExpected, internalGrace, true, false, false, false, 0,
                    selected.contract().contractId(), p.providerCode(), p.methodCode(),
                    "Chua can hanh dong, cho den het ngay " + internalGrace + " (+1 ngay an han)."
            );
        }

        // Pending COD (not yet collected by carrier) -> IN_TRANSIT
        return new ClassificationOutput(
                RootCauseCode.IN_TRANSIT,
                null, 0L, 0L,
                null, null, true, false, false, false, 0,
                selected.contract().contractId(), p.providerCode(), p.methodCode(),
                "Don COD dang van chuyen / cho doi soat trong han."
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
