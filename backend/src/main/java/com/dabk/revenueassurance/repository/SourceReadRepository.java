package com.dabk.revenueassurance.repository;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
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
                        + "JOIN settlements s ON bs.end_to_end_id = s.bank_reference "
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
