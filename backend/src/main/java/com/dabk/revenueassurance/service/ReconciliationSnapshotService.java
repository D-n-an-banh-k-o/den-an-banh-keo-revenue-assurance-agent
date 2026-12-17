package com.dabk.revenueassurance.service;

import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.CodShipmentRecord;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.GlJournalRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.NonSalesStatementResult;
import com.dabk.revenueassurance.domain.model.OpsTicketRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.ReconciliationSummaryResult;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.engine.ReconciliationEngineService;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Caches the deterministic reconciliation snapshot over the read-only source SQLite DB
 * so API endpoints across all 40 merchants respond in a few milliseconds (< 500ms SLA).
 */
@Service
public class ReconciliationSnapshotService {

    public record Snapshot(
            ReconciliationSummaryResult summary,
            Map<String, MerchantRecord> merchantsById,
            Map<String, OrderRecord> ordersById,
            Map<String, ReconciliationCaseResult> casesByOrderId,
            Map<String, List<ReconciliationCaseResult>> casesByMerchantId,
            Map<String, List<NonSalesStatementResult>> nonSalesByMerchantId,
            Map<String, PaymentRecord> paymentsById,
            Map<String, SettlementRecord> settlementsById,
            Map<String, List<SettlementLineRecord>> settlementLinesByOrderChannelRef,
            Map<String, List<SettlementLineRecord>> settlementLinesByProviderTxnId,
            Map<String, BankStatementRecord> bankStatementsById,
            Map<String, List<BankStatementRecord>> bankStatementsByMerchantId,
            Map<String, List<RefundRecord>> refundsByOrderId,
            Map<String, List<RefundRecord>> refundsByPaymentId,
            Map<String, List<CodShipmentRecord>> codShipmentsByOrderId,
            Map<String, ArSubledgerRecord> arByOrderId,
            Map<String, List<GlJournalRecord>> glJournalsByOrderId,
            Map<String, List<OpsTicketRecord>> ticketsByOrderId,
            Map<String, List<OpsTicketRecord>> ticketsByMerchantId,
            Map<String, ContractRecord> contractsById
    ) {
    }

    private final SourceReadRepository sourceReadRepository;
    private final ReconciliationEngineService reconciliationEngineService;
    private volatile Snapshot cachedSnapshot;

    public ReconciliationSnapshotService(
            SourceReadRepository sourceReadRepository,
            ReconciliationEngineService reconciliationEngineService) {
        this.sourceReadRepository = sourceReadRepository;
        this.reconciliationEngineService = reconciliationEngineService;
    }

    public Snapshot getSnapshot() {
        Snapshot current = cachedSnapshot;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cachedSnapshot == null) {
                cachedSnapshot = buildSnapshot();
            }
            return cachedSnapshot;
        }
    }

    private Snapshot buildSnapshot() {
        ReconciliationSummaryResult summary = reconciliationEngineService.reconcileAll();

        Map<String, MerchantRecord> merchantsById = sourceReadRepository.loadAllMerchants().stream()
                .collect(Collectors.toMap(MerchantRecord::merchantId, Function.identity()));
        Map<String, OrderRecord> ordersById = sourceReadRepository.loadAllOrders().stream()
                .collect(Collectors.toMap(OrderRecord::orderId, Function.identity()));
        Map<String, ReconciliationCaseResult> casesByOrderId = summary.orderCases().stream()
                .collect(Collectors.toMap(ReconciliationCaseResult::orderId, Function.identity()));
        Map<String, List<ReconciliationCaseResult>> casesByMerchantId = summary.orderCases().stream()
                .collect(Collectors.groupingBy(ReconciliationCaseResult::merchantId));
        Map<String, List<NonSalesStatementResult>> nonSalesByMerchantId = summary.nonSalesStatements().stream()
                .collect(Collectors.groupingBy(NonSalesStatementResult::merchantId));

        Map<String, PaymentRecord> paymentsById = sourceReadRepository.loadAllPayments().stream()
                .collect(Collectors.toMap(PaymentRecord::paymentId, Function.identity()));
        Map<String, SettlementRecord> settlementsById = sourceReadRepository.loadAllSettlements().stream()
                .collect(Collectors.toMap(SettlementRecord::settlementId, Function.identity()));

        List<SettlementLineRecord> allLines = sourceReadRepository.loadAllSettlementLines();
        Map<String, List<SettlementLineRecord>> linesByChannelRef = allLines.stream()
                .filter(sl -> JdbcValueHelper.strip(sl.channelOrderRef()) != null)
                .collect(Collectors.groupingBy(sl ->
                        sl.merchantId() + "::" + JdbcValueHelper.strip(sl.channelOrderRef())));
        Map<String, List<SettlementLineRecord>> linesByTxnId = allLines.stream()
                .filter(sl -> JdbcValueHelper.strip(sl.providerTxnId()) != null)
                .collect(Collectors.groupingBy(sl ->
                        sl.merchantId() + "::" + JdbcValueHelper.strip(sl.providerTxnId())));

        List<BankStatementRecord> allBankStatements = sourceReadRepository.loadAllBankStatements();
        Map<String, BankStatementRecord> bankStatementsById = allBankStatements.stream()
                .collect(Collectors.toMap(BankStatementRecord::statementLineId, Function.identity()));
        Map<String, List<BankStatementRecord>> bankStatementsByMerchantId = allBankStatements.stream()
                .collect(Collectors.groupingBy(BankStatementRecord::merchantId));

        List<RefundRecord> allRefunds = sourceReadRepository.loadAllRefunds();
        Map<String, List<RefundRecord>> refundsByOrderId = allRefunds.stream()
                .filter(r -> JdbcValueHelper.strip(r.orderId()) != null)
                .collect(Collectors.groupingBy(RefundRecord::orderId));
        Map<String, List<RefundRecord>> refundsByPaymentId = allRefunds.stream()
                .filter(r -> JdbcValueHelper.strip(r.paymentId()) != null)
                .collect(Collectors.groupingBy(RefundRecord::paymentId));

        Map<String, List<CodShipmentRecord>> codShipmentsByOrderId = sourceReadRepository.loadAllCodShipments().stream()
                .collect(Collectors.groupingBy(CodShipmentRecord::orderId));
        Map<String, ArSubledgerRecord> arByOrderId = sourceReadRepository.loadAllArSubledger().stream()
                .collect(Collectors.toMap(ArSubledgerRecord::orderId, Function.identity()));
        Map<String, List<GlJournalRecord>> glJournalsByOrderId = sourceReadRepository.loadAllGlJournals().stream()
                .filter(g -> JdbcValueHelper.strip(g.orderId()) != null)
                .collect(Collectors.groupingBy(GlJournalRecord::orderId));

        List<OpsTicketRecord> allTickets = sourceReadRepository.loadAllOpsTickets();
        Map<String, List<OpsTicketRecord>> ticketsByOrderId = allTickets.stream()
                .filter(t -> JdbcValueHelper.strip(t.orderId()) != null)
                .collect(Collectors.groupingBy(OpsTicketRecord::orderId));
        Map<String, List<OpsTicketRecord>> ticketsByMerchantId = allTickets.stream()
                .collect(Collectors.groupingBy(OpsTicketRecord::merchantId));

        Map<String, ContractRecord> contractsById = sourceReadRepository.loadAllContracts().stream()
                .collect(Collectors.toMap(ContractRecord::contractId, Function.identity()));

        return new Snapshot(
                summary,
                merchantsById,
                ordersById,
                casesByOrderId,
                casesByMerchantId,
                nonSalesByMerchantId,
                paymentsById,
                settlementsById,
                linesByChannelRef,
                linesByTxnId,
                bankStatementsById,
                bankStatementsByMerchantId,
                refundsByOrderId,
                refundsByPaymentId,
                codShipmentsByOrderId,
                arByOrderId,
                glJournalsByOrderId,
                ticketsByOrderId,
                ticketsByMerchantId,
                contractsById
        );
    }
}
