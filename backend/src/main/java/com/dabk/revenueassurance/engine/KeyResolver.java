package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Resolves the 4 binding join keys across sales_orders, payments, and settlement_lines:
 * 1) TRIM(channel_order_ref) normalization
 * 2) Prefer TRIM(payments.provider_order_ref) over payments.order_id when conflicting
 * 3) Join settlement_lines via provider_txn_id first, then TRIM(channel_order_ref)
 * 4) Exclude unlinked adjustment lines from per-order allocation
 */
@Component
public class KeyResolver {

    public record OrderRefKey(String merchantId, String normalizedRef) {
    }

    public record ResolvedPayment(PaymentRecord payment, String resolvedOrderId, boolean mappingMismatch) {
    }

    public record ResolvedOrderLinks(
            Map<String, List<ResolvedPayment>> paymentsByOrderId,
            Map<String, List<SettlementLineRecord>> settlementLinesByOrderId
    ) {
    }

    public ResolvedOrderLinks resolve(
            List<OrderRecord> orders,
            List<PaymentRecord> payments,
            List<SettlementLineRecord> settlementLines) {

        Map<OrderRefKey, String> orderIdByRef = new HashMap<>();
        for (OrderRecord order : orders) {
            String ref = JdbcValueHelper.strip(order.channelOrderRef());
            if (ref != null) {
                orderIdByRef.put(new OrderRefKey(order.merchantId(), ref), order.orderId());
            }
        }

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

        Map<String, List<SettlementLineRecord>> settlementLinesByOrderId = new HashMap<>();
        for (SettlementLineRecord sl : settlementLines) {
            String ref = JdbcValueHelper.strip(sl.channelOrderRef());
            if ("adjustment".equals(sl.lineType()) && ref == null) {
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

        return new ResolvedOrderLinks(paymentsByOrderId, settlementLinesByOrderId);
    }
}
