package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.NonSalesStatementResult;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.PeriodAdjustmentResult;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Resolves the 4 binding join keys across sales_orders, payments, settlement_lines,
 * settlements, and bank_statement with strict tenant isolation:
 * 1) Composite key (merchant_id, bank_reference) == (merchant_id, end_to_end_id) [Issue #10]
 * 2) Join settlement_lines -> payments via provider_txn_id (priority 1), TRIM(channel_order_ref) (priority 2)
 * 3) TRIM(channel_order_ref) normalization
 * 4) Prefer TRIM(payments.provider_order_ref) over payments.order_id when conflicting
 */
@Component
public class KeyResolver {

    public record OrderRefKey(String merchantId, String normalizedRef) {
    }

    public record MerchantEndToEndKey(String merchantId, String endToEndId) {
    }

    public record ResolvedPayment(PaymentRecord payment, String resolvedOrderId, boolean mappingMismatch) {
    }

    public record ResolvedOrderLinks(
            Map<String, List<ResolvedPayment>> paymentsByOrderId,
            Map<String, List<SettlementLineRecord>> settlementLinesByOrderId,
            Set<String> bankConfirmedSettlementIds,
            Map<String, String> bankStatementIdBySettlementId,
            Map<String, List<BankStatementRecord>> chargebacksByOrderId,
            Map<String, BankStatementRecord> unmatchedTransferByOrderId,
            List<NonSalesStatementResult> nonSalesStatements,
            List<PeriodAdjustmentResult> periodAdjustments
    ) {
    }

    public ResolvedOrderLinks resolve(
            List<OrderRecord> orders,
            List<PaymentRecord> payments,
            List<SettlementLineRecord> settlementLines) {
        return resolveFull(orders, payments, settlementLines, List.of(), List.of());
    }

    public ResolvedOrderLinks resolveFull(
            List<OrderRecord> orders,
            List<PaymentRecord> payments,
            List<SettlementLineRecord> settlementLines,
            List<SettlementRecord> settlements,
            List<BankStatementRecord> bankStatements) {

        Map<OrderRefKey, String> orderIdByRef = new HashMap<>();
        for (OrderRecord order : orders) {
            String ref = JdbcValueHelper.strip(order.channelOrderRef());
            if (ref != null) {
                orderIdByRef.put(new OrderRefKey(order.merchantId(), ref), order.orderId());
            }
        }

        // Key #1 (Composite Tenant-Isolated): (merchant_id, bank_reference) == (merchant_id, end_to_end_id)
        Map<MerchantEndToEndKey, BankStatementRecord> bankByCompositeKey = new HashMap<>();
        List<NonSalesStatementResult> nonSalesStatements = new ArrayList<>();
        Map<String, List<BankStatementRecord>> chargebacksByOrderId = new HashMap<>();
        List<BankStatementRecord> unmatchedCreditCandidates = new ArrayList<>();

        for (BankStatementRecord bs : bankStatements) {
            String e2e = JdbcValueHelper.strip(bs.endToEndId());
            if (e2e != null) {
                bankByCompositeKey.put(new MerchantEndToEndKey(bs.merchantId(), e2e), bs);
                continue;
            }
            String desc = bs.description() != null ? bs.description().toUpperCase() : "";
            String bankRef = bs.bankRef() != null ? bs.bankRef().toUpperCase() : "";
            if (desc.contains("TRA LAI")) {
                nonSalesStatements.add(new NonSalesStatementResult(
                        bs.statementLineId(), bs.merchantId(), "NON_SALES_INTEREST",
                        bs.bookingDate(), bs.amountVnd(), false, bs.counterparty(), bs.description()));
            } else if (desc.contains("PHI DICH VU")) {
                nonSalesStatements.add(new NonSalesStatementResult(
                        bs.statementLineId(), bs.merchantId(), "NON_SALES_BANK_FEE",
                        bs.bookingDate(), bs.amountVnd(), false, bs.counterparty(), bs.description()));
            } else if (desc.contains("BO SUNG VON")) {
                nonSalesStatements.add(new NonSalesStatementResult(
                        bs.statementLineId(), bs.merchantId(), "NON_SALES_CAPITAL_INJECTION",
                        bs.bookingDate(), bs.amountVnd(), true, bs.counterparty(), bs.description()));
            } else if (bankRef.startsWith("CB-") || desc.startsWith("CHARGEBACK")) {
                String refToken = extractLastToken(bs.description());
                String matchedOrderId = refToken != null
                        ? orderIdByRef.get(new OrderRefKey(bs.merchantId(), refToken))
                        : null;
                if (matchedOrderId != null) {
                    chargebacksByOrderId
                            .computeIfAbsent(matchedOrderId, k -> new ArrayList<>())
                            .add(bs);
                }
            } else if (bs.amountVnd() > 0) {
                unmatchedCreditCandidates.add(bs);
            }
        }

        Set<String> bankConfirmedSettlementIds = new HashSet<>();
        Map<String, String> bankStatementIdBySettlementId = new HashMap<>();
        for (SettlementRecord stl : settlements) {
            String bankRef = JdbcValueHelper.strip(stl.bankReference());
            if (bankRef != null) {
                BankStatementRecord matchedStmt =
                        bankByCompositeKey.get(new MerchantEndToEndKey(stl.merchantId(), bankRef));
                if (matchedStmt != null) {
                    bankConfirmedSettlementIds.add(stl.settlementId());
                    bankStatementIdBySettlementId.put(stl.settlementId(), matchedStmt.statementLineId());
                }
            }
        }

        // Key #4: Prefer TRIM(payments.provider_order_ref) over payments.order_id
        Map<String, List<ResolvedPayment>> paymentsByOrderId = new HashMap<>();
        Map<String, String> orderIdByProviderTxnId = new HashMap<>();

        for (PaymentRecord p : payments) {
            String provRef = JdbcValueHelper.strip(p.providerOrderRef());
            String mappedOrderId = provRef != null
                    ? orderIdByRef.get(new OrderRefKey(p.merchantId(), provRef))
                    : null;

            String resolvedOrderId = mappedOrderId != null ? mappedOrderId : p.orderId();
            boolean mismatch = mappedOrderId != null && !mappedOrderId.equals(p.orderId());

            paymentsByOrderId
                    .computeIfAbsent(resolvedOrderId, k -> new ArrayList<>())
                    .add(new ResolvedPayment(p, resolvedOrderId, mismatch));

            String txnId = JdbcValueHelper.strip(p.providerTxnId());
            if (txnId != null) {
                orderIdByProviderTxnId.put(txnId, resolvedOrderId);
            }
        }

        // Key #2 & #3 + RULE-03 period adjustments
        Map<String, List<SettlementLineRecord>> settlementLinesByOrderId = new HashMap<>();
        List<PeriodAdjustmentResult> periodAdjustments = new ArrayList<>();

        for (SettlementLineRecord sl : settlementLines) {
            String ref = JdbcValueHelper.strip(sl.channelOrderRef());
            if ("adjustment".equals(sl.lineType()) && ref == null) {
                periodAdjustments.add(new PeriodAdjustmentResult(
                        sl.lineId(), sl.settlementId(), sl.merchantId(),
                        sl.providerCode(), sl.amountVnd(), sl.lineType()));
                continue;
            }
            String txnId = JdbcValueHelper.strip(sl.providerTxnId());
            String resolvedOrderId = txnId != null ? orderIdByProviderTxnId.get(txnId) : null;
            if (resolvedOrderId == null && ref != null) {
                resolvedOrderId = orderIdByRef.get(new OrderRefKey(sl.merchantId(), ref));
            }
            if (resolvedOrderId != null) {
                settlementLinesByOrderId
                        .computeIfAbsent(resolvedOrderId, k -> new ArrayList<>())
                        .add(sl);
            }
        }

        // Match TRANSFER_UNMATCHED orders with unlinked credit bank_statement lines by (merchant_id, amount)
        Map<String, BankStatementRecord> unmatchedTransferByOrderId =
                matchPendingTransfers(orders, paymentsByOrderId, unmatchedCreditCandidates);

        return new ResolvedOrderLinks(
                paymentsByOrderId,
                settlementLinesByOrderId,
                bankConfirmedSettlementIds,
                bankStatementIdBySettlementId,
                chargebacksByOrderId,
                unmatchedTransferByOrderId,
                nonSalesStatements,
                periodAdjustments
        );
    }

    private Map<String, BankStatementRecord> matchPendingTransfers(
            List<OrderRecord> orders,
            Map<String, List<ResolvedPayment>> paymentsByOrderId,
            List<BankStatementRecord> unmatchedCreditCandidates) {

        Map<String, List<BankStatementRecord>> creditsByMerchant = new HashMap<>();
        for (BankStatementRecord bs : unmatchedCreditCandidates) {
            creditsByMerchant.computeIfAbsent(bs.merchantId(), k -> new ArrayList<>()).add(bs);
        }

        Map<String, BankStatementRecord> matched = new HashMap<>();
        Set<String> usedStmtIds = new HashSet<>();

        for (OrderRecord order : orders) {
            List<ResolvedPayment> rps = paymentsByOrderId.getOrDefault(order.orderId(), List.of());
            boolean isPendingTransfer = rps.stream()
                    .anyMatch(rp -> "TRANSFER".equals(rp.payment().methodCode())
                            && "pending".equals(rp.payment().status()));
            if (!isPendingTransfer) {
                continue;
            }
            List<BankStatementRecord> candidates = creditsByMerchant.getOrDefault(order.merchantId(), List.of());
            for (BankStatementRecord bs : candidates) {
                if (!usedStmtIds.contains(bs.statementLineId())
                        && bs.amountVnd() == order.customerPayableVnd()) {
                    matched.put(order.orderId(), bs);
                    usedStmtIds.add(bs.statementLineId());
                    break;
                }
            }
        }
        return matched;
    }

    private String extractLastToken(String text) {
        String cleaned = JdbcValueHelper.strip(text);
        if (cleaned == null) {
            return null;
        }
        String[] parts = cleaned.split("\\s+");
        return parts.length > 0 ? parts[parts.length - 1] : null;
    }
}
