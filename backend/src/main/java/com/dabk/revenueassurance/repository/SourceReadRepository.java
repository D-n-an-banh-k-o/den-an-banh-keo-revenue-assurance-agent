package com.dabk.revenueassurance.repository;

import com.dabk.revenueassurance.domain.model.ArSubledgerRecord;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.CashDrawerDailyRecord;
import com.dabk.revenueassurance.domain.model.CodShipmentRecord;
import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.GlJournalRecord;
import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.domain.model.OpsTicketRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.RefundRecord;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.domain.model.SlaPolicyRecord;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Read-only repository accessing the 18 tables of revenue_assurance.sqlite via JdbcClient.
 */
@Repository
public class SourceReadRepository {

    public record TableData(String title, List<String> columns, List<Map<String, Object>> rows) {
    }

    private final JdbcClient sourceJdbc;

    public SourceReadRepository(@Qualifier("sourceJdbcClient") JdbcClient sourceJdbc) {
        this.sourceJdbc = sourceJdbc;
    }

    public List<OrderRecord> loadAllOrders() {
        String sql = "SELECT order_id, merchant_id, channel_code, channel_order_ref, order_time, "
                + "fulfillment_status, promise_deliver_by, delivered_at, oms_payment_status, oms_settlement_status, "
                + "gmv_vnd, discount_merchant_vnd, discount_platform_vnd, "
                + "shipping_customer_vnd, shipping_merchant_vnd, seller_basis_vnd, "
                + "customer_payable_vnd, vat_rate_bps "
                + "FROM sales_orders ORDER BY order_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new OrderRecord(
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("channel_code")),
                        JdbcValueHelper.strip(rs.getObject("channel_order_ref")),
                        JdbcValueHelper.safeDateTime(rs.getObject("order_time")),
                        JdbcValueHelper.strip(rs.getObject("fulfillment_status")),
                        JdbcValueHelper.safeDateTime(rs.getObject("promise_deliver_by")),
                        JdbcValueHelper.safeDateTime(rs.getObject("delivered_at")),
                        JdbcValueHelper.strip(rs.getObject("oms_payment_status")),
                        JdbcValueHelper.strip(rs.getObject("oms_settlement_status")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("gmv_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("discount_merchant_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("discount_platform_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("shipping_customer_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("shipping_merchant_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("seller_basis_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("customer_payable_vnd")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("vat_rate_bps"))
                ))
                .list();
    }

    public List<SettlementRecord> loadAllSettlements() {
        String sql = "SELECT settlement_id, merchant_id, provider_code, settlement_date, status, "
                + "gross_credit_vnd, gross_debit_vnd, net_vnd, bank_reference, bank_account_no "
                + "FROM settlements ORDER BY settlement_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new SettlementRecord(
                        JdbcValueHelper.strip(rs.getObject("settlement_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("provider_code")),
                        JdbcValueHelper.safeDate(rs.getObject("settlement_date")),
                        JdbcValueHelper.strip(rs.getObject("status")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("gross_credit_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("gross_debit_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("net_vnd")),
                        JdbcValueHelper.strip(rs.getObject("bank_reference")),
                        JdbcValueHelper.strip(rs.getObject("bank_account_no"))
                ))
                .list();
    }

    public List<BankStatementRecord> loadAllBankStatements() {
        String sql = "SELECT statement_line_id, merchant_id, bank_name, account_no, booking_date, "
                + "amount_vnd, counterparty, description, bank_ref, end_to_end_id "
                + "FROM bank_statement ORDER BY statement_line_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new BankStatementRecord(
                        JdbcValueHelper.strip(rs.getObject("statement_line_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("bank_name")),
                        JdbcValueHelper.strip(rs.getObject("account_no")),
                        JdbcValueHelper.safeDate(rs.getObject("booking_date")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("amount_vnd")),
                        JdbcValueHelper.strip(rs.getObject("counterparty")),
                        JdbcValueHelper.strip(rs.getObject("description")),
                        JdbcValueHelper.strip(rs.getObject("bank_ref")),
                        JdbcValueHelper.strip(rs.getObject("end_to_end_id"))
                ))
                .list();
    }

    public List<RefundRecord> loadAllRefunds() {
        String sql = "SELECT refund_id, payment_id, order_id, merchant_id, provider_refund_id, "
                + "requested_at, completed_at, status, amount_vnd, reason_code "
                + "FROM refunds ORDER BY refund_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new RefundRecord(
                        JdbcValueHelper.strip(rs.getObject("refund_id")),
                        JdbcValueHelper.strip(rs.getObject("payment_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("provider_refund_id")),
                        JdbcValueHelper.safeDateTime(rs.getObject("requested_at")),
                        JdbcValueHelper.safeDateTime(rs.getObject("completed_at")),
                        JdbcValueHelper.strip(rs.getObject("status")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("amount_vnd")),
                        JdbcValueHelper.strip(rs.getObject("reason_code"))
                ))
                .list();
    }

    public List<CodShipmentRecord> loadAllCodShipments() {
        String sql = "SELECT shipment_id, order_id, merchant_id, carrier, tracking_no, delivered_at, "
                + "cod_amount_vnd, carrier_fee_vnd, expected_remit_date, remittance_status, remitted_at "
                + "FROM cod_shipments ORDER BY shipment_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new CodShipmentRecord(
                        JdbcValueHelper.strip(rs.getObject("shipment_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("carrier")),
                        JdbcValueHelper.strip(rs.getObject("tracking_no")),
                        JdbcValueHelper.safeDateTime(rs.getObject("delivered_at")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("cod_amount_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("carrier_fee_vnd")),
                        JdbcValueHelper.safeDate(rs.getObject("expected_remit_date")),
                        JdbcValueHelper.strip(rs.getObject("remittance_status")),
                        JdbcValueHelper.safeDateTime(rs.getObject("remitted_at"))
                ))
                .list();
    }

    public List<ArSubledgerRecord> loadAllArSubledger() {
        String sql = "SELECT merchant_id, order_id, invoice_ar_vnd, vat_amount_vnd, revenue_511_vnd, "
                + "fee_booked_vnd, commission_booked_vnd, withholding_booked_vnd, "
                + "shipping_expense_booked_vnd, bank_booked_vnd, cash_booked_vnd, open_ar_vnd, liability_3387_vnd "
                + "FROM ar_subledger ORDER BY order_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new ArSubledgerRecord(
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("invoice_ar_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("vat_amount_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("revenue_511_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("fee_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("commission_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("withholding_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("shipping_expense_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("bank_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("cash_booked_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("open_ar_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("liability_3387_vnd"))
                ))
                .list();
    }

    public List<CashDrawerDailyRecord> loadAllCashDrawerDaily() {
        String sql = "SELECT merchant_id, business_date, expected_cash_vnd, counted_cash_vnd, variance_vnd, note "
                + "FROM cash_drawer_daily ORDER BY merchant_id, business_date";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new CashDrawerDailyRecord(
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.safeDate(rs.getObject("business_date")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("expected_cash_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("counted_cash_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("variance_vnd")),
                        JdbcValueHelper.strip(rs.getObject("note"))
                ))
                .list();
    }

    public List<OpsTicketRecord> loadAllOpsTickets() {
        String sql = "SELECT ticket_id, merchant_id, order_id, status, priority, assigned_team, "
                + "symptom, amount_claimed_vnd, latest_note FROM ops_tickets ORDER BY ticket_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new OpsTicketRecord(
                        JdbcValueHelper.strip(rs.getObject("ticket_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("status")),
                        JdbcValueHelper.strip(rs.getObject("priority")),
                        JdbcValueHelper.strip(rs.getObject("assigned_team")),
                        JdbcValueHelper.strip(rs.getObject("symptom")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("amount_claimed_vnd")),
                        JdbcValueHelper.strip(rs.getObject("latest_note"))
                ))
                .list();
    }

    public List<MerchantRecord> loadAllMerchants() {
        String sql = "SELECT merchant_id, trade_name, business_type, vat_registered, bank_name, channels "
                + "FROM merchants ORDER BY merchant_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new MerchantRecord(
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("trade_name")),
                        JdbcValueHelper.strip(rs.getObject("business_type")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("vat_registered")) == 1,
                        JdbcValueHelper.strip(rs.getObject("bank_name")),
                        JdbcValueHelper.strip(rs.getObject("channels"))
                ))
                .list();
    }

    public List<GlJournalRecord> loadAllGlJournals() {
        String sql = "SELECT journal_id, line_no, merchant_id, order_id, posted_at, account_code, "
                + "debit_vnd, credit_vnd, memo "
                + "FROM gl_journal ORDER BY journal_id, CAST(NULLIF(line_no, '') AS INTEGER)";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new GlJournalRecord(
                        JdbcValueHelper.strip(rs.getObject("journal_id")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("line_no")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("posted_at")),
                        JdbcValueHelper.strip(rs.getObject("account_code")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("debit_vnd")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("credit_vnd")),
                        JdbcValueHelper.strip(rs.getObject("memo"))
                ))
                .list();
    }

    public List<PaymentRecord> loadAllPayments() {
        String sql = "SELECT payment_id, merchant_id, order_id, channel_code, provider_code, method_code, "
                + "provider_txn_id, provider_order_ref, initiated_at, completed_at, status, "
                + "amount_vnd, fee_vnd, net_vnd "
                + "FROM payments ORDER BY payment_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new PaymentRecord(
                        JdbcValueHelper.strip(rs.getObject("payment_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("order_id")),
                        JdbcValueHelper.strip(rs.getObject("channel_code")),
                        JdbcValueHelper.strip(rs.getObject("provider_code")),
                        JdbcValueHelper.strip(rs.getObject("method_code")),
                        JdbcValueHelper.strip(rs.getObject("provider_txn_id")),
                        JdbcValueHelper.strip(rs.getObject("provider_order_ref")),
                        JdbcValueHelper.safeDateTime(rs.getObject("initiated_at")),
                        JdbcValueHelper.safeDateTime(rs.getObject("completed_at")),
                        JdbcValueHelper.strip(rs.getObject("status")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("amount_vnd")),
                        JdbcValueHelper.safeLong(rs.getObject("fee_vnd")),
                        JdbcValueHelper.safeLong(rs.getObject("net_vnd"))
                ))
                .list();
    }

    public List<SettlementLineRecord> loadAllSettlementLines() {
        String sql = "SELECT line_id, settlement_id, merchant_id, provider_code, channel_order_ref, "
                + "provider_txn_id, line_type, amount_vnd "
                + "FROM settlement_lines ORDER BY line_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new SettlementLineRecord(
                        JdbcValueHelper.strip(rs.getObject("line_id")),
                        JdbcValueHelper.strip(rs.getObject("settlement_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("provider_code")),
                        JdbcValueHelper.strip(rs.getObject("channel_order_ref")),
                        JdbcValueHelper.strip(rs.getObject("provider_txn_id")),
                        JdbcValueHelper.strip(rs.getObject("line_type")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("amount_vnd"))
                ))
                .list();
    }

    public List<ContractRecord> loadAllContracts() {
        String sql = "SELECT contract_id, merchant_id, rail_code, provider_code, method_code, "
                + "effective_from, effective_to, percent_bps, fixed_fee_vnd, commission_bps, "
                + "payment_fee_bps, withholding_bps, sla_business_days, cutoff_hour "
                + "FROM merchant_provider_contracts ORDER BY contract_id";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new ContractRecord(
                        JdbcValueHelper.strip(rs.getObject("contract_id")),
                        JdbcValueHelper.strip(rs.getObject("merchant_id")),
                        JdbcValueHelper.strip(rs.getObject("rail_code")),
                        JdbcValueHelper.strip(rs.getObject("provider_code")),
                        JdbcValueHelper.strip(rs.getObject("method_code")),
                        JdbcValueHelper.safeDate(rs.getObject("effective_from")),
                        JdbcValueHelper.safeDate(rs.getObject("effective_to")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("percent_bps")),
                        JdbcValueHelper.safeLongOrZero(rs.getObject("fixed_fee_vnd")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("commission_bps")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("payment_fee_bps")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("withholding_bps")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("sla_business_days")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("cutoff_hour"))
                ))
                .list();
    }

    public List<SlaPolicyRecord> loadAllSlaPolicies() {
        String sql = "SELECT provider_code, method_code, sla_business_days, cutoff_hour_local, grace_business_days "
                + "FROM sla_policies ORDER BY provider_code, method_code";
        return sourceJdbc.sql(sql)
                .query((rs, rowNum) -> new SlaPolicyRecord(
                        JdbcValueHelper.strip(rs.getObject("provider_code")),
                        JdbcValueHelper.strip(rs.getObject("method_code")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("sla_business_days")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("cutoff_hour_local")),
                        JdbcValueHelper.safeIntOrZero(rs.getObject("grace_business_days"))
                ))
                .list();
    }

    public List<TableData> extractFixedOrdersBundle(List<String> orderIds) {
        String placeholders = String.join(", ", orderIds.stream().map(id -> "?").toList());
        Object[] args = orderIds.toArray();

        List<TableData> sections = new ArrayList<>();
        sections.add(queryTable("sales_orders (3 Fixed Orders)",
                "SELECT * FROM sales_orders WHERE order_id IN (" + placeholders + ") ORDER BY order_id", args));

        sections.add(queryTable("merchants (3 Fixed Orders)",
                "SELECT DISTINCT m.* FROM merchants m "
                        + "JOIN sales_orders so ON m.merchant_id = so.merchant_id "
                        + "WHERE so.order_id IN (" + placeholders + ") ORDER BY m.merchant_id", args));

        sections.add(queryTable("order_lines (3 Fixed Orders)",
                "SELECT * FROM order_lines WHERE order_id IN (" + placeholders + ") ORDER BY order_id, line_id", args));

        String paymentsSql =
                "SELECT DISTINCT p.* FROM payments p "
                        + "JOIN sales_orders so ON p.merchant_id = so.merchant_id "
                        + "WHERE so.order_id IN (" + placeholders + ") "
                        + "  AND (p.order_id = so.order_id "
                        + "       OR TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, ''))) "
                        + "ORDER BY p.payment_id";
        sections.add(queryTable("payments (3 Fixed Orders - including provider_order_ref matches)", paymentsSql, args));

        String refundsSql =
                "SELECT DISTINCT r.* FROM refunds r "
                        + "WHERE r.order_id IN (" + placeholders + ") "
                        + "   OR r.payment_id IN ("
                        + "       SELECT p.payment_id FROM payments p "
                        + "       JOIN sales_orders so ON p.merchant_id = so.merchant_id "
                        + "       WHERE so.order_id IN (" + placeholders + ") "
                        + "         AND (p.order_id = so.order_id "
                        + "              OR TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, '')))"
                        + "   ) ORDER BY r.refund_id";
        Object[] doubledArgs = concat(args, args);
        sections.add(queryTable("refunds (3 Fixed Orders)", refundsSql, doubledArgs));

        sections.add(queryTable("cod_shipments (3 Fixed Orders)",
                "SELECT * FROM cod_shipments WHERE order_id IN (" + placeholders + ") ORDER BY shipment_id", args));

        String settlementLinesSql =
                "SELECT DISTINCT sl.* FROM settlement_lines sl "
                        + "JOIN sales_orders so ON sl.merchant_id = so.merchant_id "
                        + "LEFT JOIN payments p ON p.merchant_id = so.merchant_id "
                        + "  AND (p.order_id = so.order_id "
                        + "       OR TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, ''))) "
                        + "WHERE so.order_id IN (" + placeholders + ") "
                        + "  AND (TRIM(COALESCE(sl.channel_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, '')) "
                        + "       OR (TRIM(COALESCE(sl.provider_txn_id, '')) != '' AND sl.provider_txn_id = p.provider_txn_id)) "
                        + "ORDER BY sl.line_id";
        sections.add(queryTable("settlement_lines (3 Fixed Orders - via TRIM(channel_order_ref) & provider_txn_id)",
                settlementLinesSql, args));

        String settlementsSql =
                "SELECT DISTINCT s.* FROM settlements s "
                        + "WHERE s.settlement_id IN ("
                        + "  SELECT sl.settlement_id FROM settlement_lines sl "
                        + "  JOIN sales_orders so ON sl.merchant_id = so.merchant_id "
                        + "  LEFT JOIN payments p ON p.merchant_id = so.merchant_id "
                        + "    AND (p.order_id = so.order_id "
                        + "         OR TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, ''))) "
                        + "  WHERE so.order_id IN (" + placeholders + ") "
                        + "    AND (TRIM(COALESCE(sl.channel_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, '')) "
                        + "         OR (TRIM(COALESCE(sl.provider_txn_id, '')) != '' AND sl.provider_txn_id = p.provider_txn_id))"
                        + ") ORDER BY s.settlement_id";
        sections.add(queryTable("settlements (3 Fixed Orders)", settlementsSql, args));

        String bankStmtSql =
                "SELECT DISTINCT bs.* FROM bank_statement bs "
                        + "JOIN settlements s ON bs.merchant_id = s.merchant_id AND bs.end_to_end_id = s.bank_reference "
                        + "WHERE s.settlement_id IN ("
                        + "  SELECT sl.settlement_id FROM settlement_lines sl "
                        + "  JOIN sales_orders so ON sl.merchant_id = so.merchant_id "
                        + "  LEFT JOIN payments p ON p.merchant_id = so.merchant_id "
                        + "    AND (p.order_id = so.order_id "
                        + "         OR TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, ''))) "
                        + "  WHERE so.order_id IN (" + placeholders + ") "
                        + "    AND (TRIM(COALESCE(sl.channel_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, '')) "
                        + "         OR (TRIM(COALESCE(sl.provider_txn_id, '')) != '' AND sl.provider_txn_id = p.provider_txn_id))"
                        + ") ORDER BY bs.statement_line_id";
        sections.add(queryTable("bank_statement (3 Fixed Orders)", bankStmtSql, args));

        sections.add(queryTable("ar_subledger (3 Fixed Orders)",
                "SELECT * FROM ar_subledger WHERE order_id IN (" + placeholders + ") ORDER BY order_id", args));

        sections.add(queryTable("gl_journal (3 Fixed Orders)",
                "SELECT * FROM gl_journal WHERE order_id IN (" + placeholders + ") ORDER BY order_id, journal_id, CAST(line_no AS INTEGER)", args));

        sections.add(queryTable("ops_tickets (3 Fixed Orders)",
                "SELECT * FROM ops_tickets WHERE order_id IN (" + placeholders + ") ORDER BY ticket_id", args));

        String contractsSql =
                "SELECT DISTINCT c.* FROM merchant_provider_contracts c "
                        + "JOIN sales_orders so ON c.merchant_id = so.merchant_id "
                        + "WHERE so.order_id IN (" + placeholders + ") ORDER BY c.merchant_id, c.contract_id";
        sections.add(queryTable("merchant_provider_contracts (Merchants of 3 Fixed Orders)", contractsSql, args));

        return sections;
    }

    public Map<String, TableData> extractMerchantsBundle(List<String> merchantIds) {
        String placeholders = String.join(", ", merchantIds.stream().map(id -> "?").toList());
        Object[] args = merchantIds.toArray();

        Map<String, TableData> tables = new LinkedHashMap<>();
        tables.put("merchants", queryTable("merchants",
                "SELECT * FROM merchants WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id", args));
        tables.put("bank_accounts", queryTable("bank_accounts",
                "SELECT * FROM bank_accounts WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, account_no", args));
        tables.put("sales_orders", queryTable("sales_orders",
                "SELECT * FROM sales_orders WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, order_id", args));
        tables.put("order_lines", queryTable("order_lines",
                "SELECT ol.* FROM order_lines ol JOIN sales_orders so ON ol.order_id = so.order_id "
                        + "WHERE so.merchant_id IN (" + placeholders + ") ORDER BY so.merchant_id, ol.order_id, ol.line_id", args));
        tables.put("payments", queryTable("payments",
                "SELECT * FROM payments WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, payment_id", args));
        tables.put("refunds", queryTable("refunds",
                "SELECT * FROM refunds WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, refund_id", args));
        tables.put("cod_shipments", queryTable("cod_shipments",
                "SELECT * FROM cod_shipments WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, shipment_id", args));
        tables.put("settlements", queryTable("settlements",
                "SELECT * FROM settlements WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, settlement_id", args));
        tables.put("settlement_lines", queryTable("settlement_lines",
                "SELECT * FROM settlement_lines WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, line_id", args));
        tables.put("bank_statement", queryTable("bank_statement",
                "SELECT * FROM bank_statement WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, statement_line_id", args));
        tables.put("ar_subledger", queryTable("ar_subledger",
                "SELECT * FROM ar_subledger WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, order_id", args));
        tables.put("gl_journal", queryTable("gl_journal",
                "SELECT * FROM gl_journal WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, order_id, journal_id, CAST(line_no AS INTEGER)", args));
        tables.put("cash_drawer_daily", queryTable("cash_drawer_daily",
                "SELECT * FROM cash_drawer_daily WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, business_date", args));
        tables.put("ops_tickets", queryTable("ops_tickets",
                "SELECT * FROM ops_tickets WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, ticket_id", args));
        tables.put("merchant_provider_contracts", queryTable("merchant_provider_contracts",
                "SELECT * FROM merchant_provider_contracts WHERE merchant_id IN (" + placeholders + ") ORDER BY merchant_id, contract_id", args));
        tables.put("sla_policies", queryTable("sla_policies (Reference)",
                "SELECT * FROM sla_policies ORDER BY provider_code, method_code"));
        tables.put("root_causes", queryTable("root_causes (Reference - 22 codes)",
                "SELECT * FROM root_causes ORDER BY root_cause_code"));
        return tables;
    }

    public TableData queryTable(String title, String sql, Object... params) {
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = sourceJdbc.sql(sql)
                .params(params)
                .query((ResultSet rs) -> {
                    ResultSetMetaData meta = rs.getMetaData();
                    int colCount = meta.getColumnCount();
                    for (int i = 1; i <= colCount; i++) {
                        columns.add(meta.getColumnLabel(i));
                    }
                    List<Map<String, Object>> list = new ArrayList<>();
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= colCount; i++) {
                            String colName = columns.get(i - 1);
                            Object raw = rs.getObject(i);
                            row.put(colName, convertValue(colName, raw));
                        }
                        list.add(row);
                    }
                    return list;
                });
        return new TableData(title, columns, rows);
    }

    private Object convertValue(String colName, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return raw;
        }
        String text = raw.toString();
        if (text.isBlank()) {
            return null;
        }
        if (isIntegerColumn(colName)) {
            return JdbcValueHelper.safeLong(text);
        }
        return text;
    }

    private boolean isIntegerColumn(String colName) {
        return colName.endsWith("_vnd")
                || colName.endsWith("_bps")
                || colName.equals("qty")
                || colName.equals("line_no")
                || colName.equals("sla_business_days")
                || colName.equals("cutoff_hour")
                || colName.equals("cutoff_hour_local")
                || colName.equals("grace_business_days")
                || colName.equals("vat_registered")
                || colName.equals("is_exception");
    }

    private Object[] concat(Object[] first, Object[] second) {
        Object[] result = new Object[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }
}
