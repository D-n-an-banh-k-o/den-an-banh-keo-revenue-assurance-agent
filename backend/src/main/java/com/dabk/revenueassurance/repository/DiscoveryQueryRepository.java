package com.dabk.revenueassurance.repository;

import com.dabk.revenueassurance.repository.SourceReadRepository.TableData;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * Executes the 4 exploratory SQL queries on revenue_assurance.sqlite (mode=ro)
 * for the [Synthetic Sandbox Evidence] summary sheet.
 */
@Repository
public class DiscoveryQueryRepository {

    private final SourceReadRepository sourceReadRepository;

    public DiscoveryQueryRepository(SourceReadRepository sourceReadRepository) {
        this.sourceReadRepository = sourceReadRepository;
    }

    public List<TableData> runAllDiscoveryQueries() {
        return List.of(
                queryBusinessTypeScale(),
                queryChannelPaymentStructure(),
                queryNonSalesBankStatements(),
                queryPaymentStatusDistribution(),
                queryOmsStatusDistribution(),
                queryCodRemittanceStatusDistribution()
        );
    }

    /** (a) Quy mô & tần suất đơn của 16 Hộ KD vs 24 Công ty */
    public TableData queryBusinessTypeScale() {
        String sql = """
                SELECT m.business_type AS business_type,
                       COUNT(DISTINCT m.merchant_id) AS merchant_count,
                       COUNT(so.order_id) AS order_count,
                       ROUND(1.0 * COUNT(so.order_id) / COUNT(DISTINCT m.merchant_id), 2) AS avg_orders_per_merchant,
                       SUM(CAST(NULLIF(so.gmv_vnd, '') AS INTEGER)) AS total_gmv_vnd,
                       ROUND(AVG(CAST(NULLIF(so.gmv_vnd, '') AS INTEGER)), 0) AS avg_gmv_vnd,
                       SUM(CAST(NULLIF(so.customer_payable_vnd, '') AS INTEGER)) AS total_customer_payable_vnd
                FROM merchants m
                LEFT JOIN sales_orders so ON m.merchant_id = so.merchant_id
                GROUP BY m.business_type
                ORDER BY merchant_count DESC
                """;
        return sourceReadRepository.queryTable(
                "(a) Quy mo & Tan suat don: 16 Ho kinh doanh vs 24 Cong ty", sql);
    }

    /** (b) Cơ cấu đơn & giá trị theo từng kênh & phương thức thanh toán */
    public TableData queryChannelPaymentStructure() {
        String sql = """
                SELECT so.channel_code AS channel_code,
                       COALESCE(p.method_code, 'NO_PAYMENT') AS method_code,
                       COALESCE(p.provider_code, 'NO_PAYMENT') AS provider_code,
                       COUNT(DISTINCT so.order_id) AS order_count,
                       ROUND(100.0 * COUNT(DISTINCT so.order_id) / (SELECT COUNT(*) FROM sales_orders), 2) AS pct_orders,
                       SUM(CAST(NULLIF(so.gmv_vnd, '') AS INTEGER)) AS total_gmv_vnd,
                       SUM(CAST(NULLIF(so.customer_payable_vnd, '') AS INTEGER)) AS total_customer_payable_vnd,
                       ROUND(100.0 * SUM(CAST(NULLIF(so.customer_payable_vnd, '') AS INTEGER))
                             / (SELECT SUM(CAST(NULLIF(customer_payable_vnd, '') AS INTEGER)) FROM sales_orders), 2) AS pct_payable_value
                FROM sales_orders so
                LEFT JOIN payments p
                  ON p.merchant_id = so.merchant_id
                 AND (TRIM(COALESCE(p.provider_order_ref, '')) = TRIM(COALESCE(so.channel_order_ref, ''))
                      OR (NULLIF(TRIM(COALESCE(p.provider_order_ref, '')), '') IS NULL AND p.order_id = so.order_id))
                GROUP BY so.channel_code,
                         COALESCE(p.method_code, 'NO_PAYMENT'),
                         COALESCE(p.provider_code, 'NO_PAYMENT')
                ORDER BY order_count DESC
                """;
        return sourceReadRepository.queryTable(
                "(b) Co cau don & gia tri theo tung kenh / phuong thuc thanh toan", sql);
    }

    /** (c) Tổng giá trị & tỷ trọng giao dịch sao kê phi doanh thu (TRA LAI, PHI DICH VU, BO SUNG VON) */
    public TableData queryNonSalesBankStatements() {
        String sql = """
                WITH classified AS (
                  SELECT statement_line_id,
                         CAST(NULLIF(amount_vnd, '') AS INTEGER) AS amt,
                         CASE
                           WHEN description LIKE '%TRA LAI%' THEN 'TRA_LAI_TIEN_GUI'
                           WHEN description LIKE '%PHI DICH VU%' THEN 'PHI_DICH_VU_TAI_KHOAN'
                           WHEN description LIKE '%BO SUNG VON%' THEN 'BO_SUNG_VON_LUU_DONG'
                           WHEN NULLIF(TRIM(COALESCE(end_to_end_id, '')), '') IS NOT NULL THEN 'SETTLEMENT_PAYOUT'
                           WHEN description LIKE '%CHARGEBACK%' THEN 'CHARGEBACK_DEBIT'
                           ELSE 'OTHER_OR_CUSTOMER_TRANSFER'
                         END AS txn_category
                  FROM bank_statement
                )
                SELECT txn_category,
                       COUNT(*) AS line_count,
                       ROUND(100.0 * COUNT(*) / (SELECT COUNT(*) FROM bank_statement), 2) AS pct_lines,
                       SUM(amt) AS net_amount_vnd,
                       SUM(ABS(amt)) AS gross_abs_amount_vnd,
                       ROUND(100.0 * SUM(ABS(amt))
                             / (SELECT SUM(ABS(CAST(NULLIF(amount_vnd, '') AS INTEGER))) FROM bank_statement), 2) AS pct_abs_volume
                FROM classified
                GROUP BY txn_category
                ORDER BY gross_abs_amount_vnd DESC
                """;
        return sourceReadRepository.queryTable(
                "(c) Tong gia tri & ty trong giao dich sao ke phi doanh thu (bank_statement)", sql);
    }

    /** (d.1) Phân bổ trạng thái giao dịch cổng thanh toán (payments.status) */
    public TableData queryPaymentStatusDistribution() {
        String sql = """
                SELECT status AS payment_status,
                       COUNT(*) AS payment_count,
                       ROUND(100.0 * COUNT(*) / (SELECT COUNT(*) FROM payments), 2) AS pct_payments,
                       SUM(CAST(NULLIF(amount_vnd, '') AS INTEGER)) AS total_amount_vnd
                FROM payments
                GROUP BY status
                ORDER BY payment_count DESC
                """;
        return sourceReadRepository.queryTable(
                "(d.1) Phan bo trang thai thanh toan tai cong (payments.status)", sql);
    }

    /** (d.2) Phân bổ trạng thái thanh toán & quyết toán trên OMS (sales_orders) */
    public TableData queryOmsStatusDistribution() {
        String sql = """
                SELECT oms_payment_status,
                       oms_settlement_status,
                       COUNT(*) AS order_count,
                       ROUND(100.0 * COUNT(*) / (SELECT COUNT(*) FROM sales_orders), 2) AS pct_orders,
                       SUM(CAST(NULLIF(customer_payable_vnd, '') AS INTEGER)) AS total_customer_payable_vnd
                FROM sales_orders
                GROUP BY oms_payment_status, oms_settlement_status
                ORDER BY order_count DESC
                """;
        return sourceReadRepository.queryTable(
                "(d.2) Phan bo trang thai thanh toan & quyet toan tren OMS (sales_orders)", sql);
    }

    /** (d.3) Phân bổ trạng thái nộp tiền COD (cod_shipments.remittance_status) */
    public TableData queryCodRemittanceStatusDistribution() {
        String sql = """
                SELECT remittance_status,
                       COUNT(*) AS shipment_count,
                       ROUND(100.0 * COUNT(*) / (SELECT COUNT(*) FROM cod_shipments), 2) AS pct_shipments,
                       SUM(CAST(NULLIF(cod_amount_vnd, '') AS INTEGER)) AS total_cod_vnd,
                       SUM(CAST(NULLIF(carrier_fee_vnd, '') AS INTEGER)) AS total_carrier_fee_vnd
                FROM cod_shipments
                GROUP BY remittance_status
                ORDER BY shipment_count DESC
                """;
        return sourceReadRepository.queryTable(
                "(d.3) Phan bo trang thai doi soat & nop tien COD (cod_shipments)", sql);
    }
}
