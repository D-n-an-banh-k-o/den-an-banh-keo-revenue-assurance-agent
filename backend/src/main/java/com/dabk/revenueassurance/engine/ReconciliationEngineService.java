package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.CashDrawerDailyRecord;
import com.dabk.revenueassurance.domain.model.CodShipmentRecord;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OpsTicketRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.ReconciliationSummaryResult;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.domain.model.SlaPolicyRecord;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedOrderLinks;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedPayment;
import com.dabk.revenueassurance.engine.RootCauseClassifier.ClassificationOutput;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Full deterministic reconciliation engine across all 2,400 orders, non-sales bank statements,
 * period adjustments, and daily cash drawer checks (MS2-05).
 */
@Service
public class ReconciliationEngineService {

    private final SourceReadRepository sourceReadRepository;
    private final KeyResolver keyResolver;
    private final RootCauseClassifier rootCauseClassifier;

    public ReconciliationEngineService(
            SourceReadRepository sourceReadRepository,
            KeyResolver keyResolver,
            RootCauseClassifier rootCauseClassifier) {
        this.sourceReadRepository = sourceReadRepository;
        this.keyResolver = keyResolver;
        this.rootCauseClassifier = rootCauseClassifier;
    }

    public ReconciliationSummaryResult reconcileAll() {
        long startNs = System.nanoTime();

        List<OrderRecord> orders = sourceReadRepository.loadAllOrders();
        Map<String, MerchantRecord> merchants = sourceReadRepository.loadAllMerchants().stream()
                .collect(Collectors.toMap(MerchantRecord::merchantId, m -> m));
        List<PaymentRecord> payments = sourceReadRepository.loadAllPayments();
        List<SettlementLineRecord> settlementLines = sourceReadRepository.loadAllSettlementLines();
        List<SettlementRecord> settlements = sourceReadRepository.loadAllSettlements();
        List<BankStatementRecord> bankStatements = sourceReadRepository.loadAllBankStatements();
        Map<String, List<RefundRecord>> refundsByOrder = sourceReadRepository.loadAllRefunds().stream()
                .collect(Collectors.groupingBy(RefundRecord::orderId));
        Map<String, List<CodShipmentRecord>> codByOrder = sourceReadRepository.loadAllCodShipments().stream()
                .collect(Collectors.groupingBy(CodShipmentRecord::orderId));
        Map<String, ArSubledgerRecord> arByOrder = sourceReadRepository.loadAllArSubledger().stream()
                .collect(Collectors.toMap(ArSubledgerRecord::orderId, a -> a));
        Map<String, List<OpsTicketRecord>> ticketsByOrder = sourceReadRepository.loadAllOpsTickets().stream()
                .collect(Collectors.groupingBy(OpsTicketRecord::orderId));
        List<CashDrawerDailyRecord> cashDrawers = sourceReadRepository.loadAllCashDrawerDaily();
        Map<String, List<ContractRecord>> contractsByMerchant = sourceReadRepository.loadAllContracts().stream()
                .collect(Collectors.groupingBy(ContractRecord::merchantId));
        Map<String, SlaPolicyRecord> slaByKey = sourceReadRepository.loadAllSlaPolicies().stream()
                .collect(Collectors.toMap(s -> s.providerCode() + "::" + s.methodCode(), s -> s));

        ResolvedOrderLinks links = keyResolver.resolveFull(
                orders, payments, settlementLines, settlements, bankStatements);

        Map<String, Long> cashShortageByOrder = attributeCashDrawerShortages(
                orders, links.paymentsByOrderId(), cashDrawers);

        List<ReconciliationCaseResult> orderCases = new ArrayList<>(orders.size());
        Map<RootCauseCode, Long> counts = new EnumMap<>(RootCauseCode.class);
        for (RootCauseCode code : RootCauseCode.values()) {
            counts.put(code, 0L);
        }

        for (OrderRecord order : orders) {
            List<ResolvedPayment> orderPayments =
                    links.paymentsByOrderId().getOrDefault(order.orderId(), List.of());
            List<SettlementLineRecord> orderLines =
                    links.settlementLinesByOrderId().getOrDefault(order.orderId(), List.of());

            ClassificationOutput out = rootCauseClassifier.classify(
                    order,
                    merchants.get(order.merchantId()),
                    orderPayments,
                    orderLines,
                    links.bankConfirmedSettlementIds(),
                    refundsByOrder.getOrDefault(order.orderId(), List.of()),
                    codByOrder.getOrDefault(order.orderId(), List.of()),
                    links.chargebacksByOrderId().getOrDefault(order.orderId(), List.of()),
                    links.unmatchedTransferByOrderId().get(order.orderId()),
                    arByOrder.get(order.orderId()),
                    ticketsByOrder.getOrDefault(order.orderId(), List.of()),
                    contractsByMerchant.getOrDefault(order.merchantId(), List.of()),
                    slaByKey,
                    cashShortageByOrder.get(order.orderId()),
                    links.misallocatedSourceOrderIds().contains(order.orderId())
            );

            List<String> paymentIds = orderPayments.stream()
                    .map(rp -> rp.payment().paymentId())
                    .distinct()
                    .toList();
            List<String> settlementIds = orderLines.stream()
                    .map(SettlementLineRecord::settlementId)
                    .distinct()
                    .toList();
            List<String> bankIds = new ArrayList<>();
            for (String stlId : settlementIds) {
                String stmtId = links.bankStatementIdBySettlementId().get(stlId);
                if (stmtId != null) {
                    bankIds.add(stmtId);
                }
            }
            for (BankStatementRecord cb : links.chargebacksByOrderId().getOrDefault(order.orderId(), List.of())) {
                bankIds.add(cb.statementLineId());
            }
            BankStatementRecord unmatchedTx = links.unmatchedTransferByOrderId().get(order.orderId());
            if (unmatchedTx != null) {
                bankIds.add(unmatchedTx.statementLineId());
            }
            List<String> shipmentIds = codByOrder.getOrDefault(order.orderId(), List.of()).stream()
                    .map(CodShipmentRecord::shipmentId)
                    .toList();
            List<String> ticketIds = ticketsByOrder.getOrDefault(order.orderId(), List.of()).stream()
                    .map(OpsTicketRecord::ticketId)
                    .toList();

            ReconciliationCaseResult result = new ReconciliationCaseResult(
                    "CASE-" + order.orderId(),
                    order.merchantId(),
                    "ORDER",
                    order.orderId(),
                    order.channelCode(),
                    JdbcValueHelper.strip(order.channelOrderRef()),
                    out.providerCode(),
                    out.methodCode(),
                    out.rootCauseCode(),
                    out.rootCauseCode().priorityTier(),
                    out.rootCauseCode().bucketType(),
                    out.rootCauseCode().isException(),
                    order.gmvVnd(),
                    order.customerPayableVnd(),
                    out.contractualNetVnd(),
                    out.actualSettledVnd(),
                    out.openExposureVnd(),
                    out.expectedPayoutDate(),
                    out.graceDeadline(),
                    out.inTransit(),
                    out.overdue(),
                    out.railAssumedDomestic(),
                    out.affectsBooks(),
                    out.approvalRequiredLevels(),
                    out.rootCauseCode().defaultOwner(),
                    out.contractId(),
                    paymentIds,
                    settlementIds,
                    bankIds.stream().distinct().toList(),
                    shipmentIds,
                    ticketIds,
                    out.findingSummary()
            );

            orderCases.add(result);
            counts.merge(out.rootCauseCode(), 1L, Long::sum);
        }

        // Customer-Money-First sorting: P1 -> P2 -> P3 -> P4, then abs(openExposure) descending
        orderCases.sort(Comparator
                .comparingInt((ReconciliationCaseResult c) -> c.priorityTier().rank())
                .thenComparing(Comparator.comparingLong((ReconciliationCaseResult c) ->
                        Math.abs(c.openExposureVnd())).reversed())
                .thenComparing(ReconciliationCaseResult::orderId));

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new ReconciliationSummaryResult(
                orderCases,
                links.nonSalesStatements(),
                links.periodAdjustments(),
                counts,
                elapsedMs
        );
    }

    /**
     * RULE-04: Attributes negative cash_drawer_daily variance to the single CASH success order
     * of (merchant_id, business_date) with max (customer_payable_vnd, order_id).
     */
    private Map<String, Long> attributeCashDrawerShortages(
            List<OrderRecord> orders,
            Map<String, List<ResolvedPayment>> paymentsByOrderId,
            List<CashDrawerDailyRecord> cashDrawers) {

        record MerchantDateKey(String merchantId, LocalDate date) {
        }

        Map<MerchantDateKey, List<OrderRecord>> cashOrdersByDay = new HashMap<>();
        Map<MerchantDateKey, Long> cashCollectedSumByDay = new HashMap<>();
        for (OrderRecord order : orders) {
            List<ResolvedPayment> rps = paymentsByOrderId.getOrDefault(order.orderId(), List.of());
            for (ResolvedPayment rp : rps) {
                PaymentRecord p = rp.payment();
                if ("CASH".equals(p.methodCode()) && "success".equals(p.status())) {
                    LocalDate d = (p.completedAt() != null ? p.completedAt() : order.orderTime())
                            .withZoneSameInstant(JdbcValueHelper.VN_ZONE)
                            .toLocalDate();
                    MerchantDateKey dayKey = new MerchantDateKey(order.merchantId(), d);
                    cashOrdersByDay
                            .computeIfAbsent(dayKey, k -> new ArrayList<>())
                            .add(order);
                    cashCollectedSumByDay.merge(dayKey, p.amountVnd(), Long::sum);
                    break;
                }
            }
        }

        Map<String, Long> shortageByOrder = new HashMap<>();
        for (CashDrawerDailyRecord drawer : cashDrawers) {
            MerchantDateKey dayKey = new MerchantDateKey(drawer.merchantId(), drawer.businessDate());
            long expectedCash = cashCollectedSumByDay.getOrDefault(dayKey, 0L);
            long computedVariance = drawer.countedCashVnd() - expectedCash;
            if (computedVariance < 0 && expectedCash > 0) {
                List<OrderRecord> candidates = cashOrdersByDay.getOrDefault(dayKey, List.of());
                candidates.stream()
                        .max(Comparator
                                .comparingLong(OrderRecord::customerPayableVnd)
                                .thenComparing(OrderRecord::orderId))
                        .ifPresent(target -> shortageByOrder.put(
                                target.orderId(), Math.abs(computedVariance)));
            }
        }
        return shortageByOrder;
    }
}
