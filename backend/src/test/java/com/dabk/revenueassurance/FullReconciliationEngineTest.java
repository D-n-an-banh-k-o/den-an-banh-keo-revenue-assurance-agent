package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dabk.revenueassurance.domain.enums.BucketType;
import com.dabk.revenueassurance.domain.enums.PriorityTier;
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import com.dabk.revenueassurance.domain.model.BankStatementRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.ReconciliationCaseResult;
import com.dabk.revenueassurance.domain.model.ReconciliationSummaryResult;
import com.dabk.revenueassurance.domain.model.SettlementLineRecord;
import com.dabk.revenueassurance.domain.model.SettlementRecord;
import com.dabk.revenueassurance.engine.KeyResolver;
import com.dabk.revenueassurance.engine.KeyResolver.ResolvedOrderLinks;
import com.dabk.revenueassurance.engine.ReconciliationEngineService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
class FullReconciliationEngineTest {

    @Autowired
    private ReconciliationEngineService reconciliationEngineService;

    @Autowired
    private KeyResolver keyResolver;

    @Autowired
    @Qualifier("appJdbcClient")
    private JdbcClient appJdbc;

    @Test
    void reconcilesAll2400OrdersUnder5SecondsAndMatches4GroundTruthCases() {
        ReconciliationSummaryResult summary = reconciliationEngineService.reconcileAll();

        System.out.println("=== FULL ENGINE TIMING: " + summary.executionTimeMs() + " ms ===");
        summary.countsByRootCause().forEach((code, cnt) ->
                System.out.println("  " + code + " = " + cnt));

        assertThat(summary.orderCases()).hasSize(2400);
        assertThat(summary.executionTimeMs()).isLessThan(5000L);

        // RULE-03: 284 non-sales bank statements (160 interest + 120 bank fee + 4 capital injection) & 24 adjustments
        assertThat(summary.nonSalesStatements()).hasSize(284);
        assertThat(summary.nonSalesStatements().stream().filter(n -> n.amlSignal()).count()).isEqualTo(4L);
        assertThat(summary.periodAdjustments()).hasSize(24);

        // Every single one of the 22 root causes must be evaluated cleanly; check key counts
        assertThat(summary.countsByRootCause().values().stream().allMatch(cnt -> cnt > 0)).isTrue();
        assertThat(summary.countsByRootCause().get(RootCauseCode.IN_TRANSIT)).isEqualTo(220L);
        assertThat(summary.countsByRootCause().get(RootCauseCode.SETTLEMENT_LATE)).isEqualTo(25L);
        assertThat(summary.countsByRootCause().get(RootCauseCode.COD_NOT_REMITTED)).isEqualTo(25L);
        assertThat(summary.countsByRootCause().get(RootCauseCode.CASH_DRAWER_SHORT)).isEqualTo(15L);

        long totalCashShortage = summary.orderCases().stream()
                .filter(c -> c.rootCauseCode() == RootCauseCode.CASH_DRAWER_SHORT)
                .mapToLong(ReconciliationCaseResult::openExposureVnd)
                .sum();
        assertThat(totalCashShortage).isEqualTo(1_022_000L);

        // Verify 0 IN_TRANSIT orders marked as exception or non-zero exposure
        assertThat(summary.orderCases().stream()
                .filter(c -> c.rootCauseCode() == RootCauseCode.IN_TRANSIT)
                .allMatch(c -> !c.isException() && c.openExposureVnd() == 0L && c.approvalRequiredLevels() == 0))
                .isTrue();

        Map<String, ReconciliationCaseResult> byOrder = summary.orderCases().stream()
                .collect(Collectors.toMap(ReconciliationCaseResult::orderId, c -> c));

        // GroundTruth #1: ORD-00373 (MCH-011, P1 RED, DUPLICATE_CAPTURE, -922.807đ, 2 levels)
        ReconciliationCaseResult ord373 = byOrder.get("ORD-00373");
        assertThat(ord373.merchantId()).isEqualTo("MCH-011");
        assertThat(ord373.rootCauseCode()).isEqualTo(RootCauseCode.DUPLICATE_CAPTURE);
        assertThat(ord373.priorityTier()).isEqualTo(PriorityTier.P1);
        assertThat(ord373.bucket()).isEqualTo(BucketType.RED);
        assertThat(ord373.isException()).isTrue();
        assertThat(ord373.contractualNetVnd()).isEqualTo(922_807L);
        assertThat(ord373.actualSettledVnd()).isEqualTo(1_845_614L);
        assertThat(ord373.openExposureVnd()).isEqualTo(-922_807L);
        assertThat(ord373.approvalRequiredLevels()).isEqualTo(2);
        assertThat(ord373.paymentIds()).containsExactlyInAnyOrder("PAY-000368", "PAY-000369");

        // GroundTruth #2: ORD-00047 (MCH-018, P2 YELLOW, COD_NOT_REMITTED, +418.460đ, 1 level)
        ReconciliationCaseResult ord47 = byOrder.get("ORD-00047");
        assertThat(ord47.merchantId()).isEqualTo("MCH-018");
        assertThat(ord47.rootCauseCode()).isEqualTo(RootCauseCode.COD_NOT_REMITTED);
        assertThat(ord47.priorityTier()).isEqualTo(PriorityTier.P2);
        assertThat(ord47.bucket()).isEqualTo(BucketType.YELLOW);
        assertThat(ord47.isException()).isTrue();
        assertThat(ord47.contractualNetVnd()).isEqualTo(418_460L);
        assertThat(ord47.openExposureVnd()).isEqualTo(418_460L);
        assertThat(ord47.expectedPayoutDate()).isEqualTo(LocalDate.of(2026, 9, 14));
        assertThat(ord47.approvalRequiredLevels()).isEqualTo(1);
        assertThat(ord47.defaultOwner()).isEqualTo("carrier_ops");

        // GroundTruth #3: ORD-02186 (MCH-018, P4 GREEN, IN_TRANSIT, 0đ, 0 levels)
        ReconciliationCaseResult ord2186 = byOrder.get("ORD-02186");
        assertThat(ord2186.merchantId()).isEqualTo("MCH-018");
        assertThat(ord2186.rootCauseCode()).isEqualTo(RootCauseCode.IN_TRANSIT);
        assertThat(ord2186.priorityTier()).isEqualTo(PriorityTier.P4);
        assertThat(ord2186.bucket()).isEqualTo(BucketType.GREEN);
        assertThat(ord2186.isException()).isFalse();
        assertThat(ord2186.openExposureVnd()).isEqualTo(0L);
        assertThat(ord2186.expectedPayoutDate()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(ord2186.graceDeadline()).isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(ord2186.approvalRequiredLevels()).isEqualTo(0);

        // GroundTruth #4: ORD-01386 (MCH-002 HKD, P3 YELLOW, STALE_FEE_SCHEDULE, 0đ, exc=true, 2 levels)
        ReconciliationCaseResult ord1386 = byOrder.get("ORD-01386");
        assertThat(ord1386.merchantId()).isEqualTo("MCH-002");
        assertThat(ord1386.rootCauseCode()).isEqualTo(RootCauseCode.STALE_FEE_SCHEDULE);
        assertThat(ord1386.priorityTier()).isEqualTo(PriorityTier.P3);
        assertThat(ord1386.bucket()).isEqualTo(BucketType.YELLOW);
        assertThat(ord1386.isException()).isTrue();
        assertThat(ord1386.contractualNetVnd()).isEqualTo(135_930L);
        assertThat(ord1386.actualSettledVnd()).isEqualTo(135_930L);
        assertThat(ord1386.openExposureVnd()).isEqualTo(0L);
        assertThat(ord1386.affectsBooks()).isTrue();
        assertThat(ord1386.approvalRequiredLevels()).isEqualTo(2);
        assertThat(ord1386.ticketIds()).contains("TKT-000049");

        // Customer-Money-First sorting: first cases must be P1 RED
        assertThat(summary.orderCases().getFirst().priorityTier()).isEqualTo(PriorityTier.P1);
    }

    @Test
    void enforcesIssue10CompositeKeyTenantIsolationInJoin1() {
        // Two different merchants share the exact same end_to_end_id:
        // KeyResolver MUST NOT link MCH-001's settlement to MCH-002's bank statement.
        SettlementRecord stlMch1 = new SettlementRecord(
                "STL-T1", "MCH-001", "VNPAY", LocalDate.of(2026, 10, 1),
                "paid", 100_000L, 0L, 100_000L, "SHARED-E2E-999", "88001");
        BankStatementRecord stmtMch2 = new BankStatementRecord(
                "BNK-T2", "MCH-002", "VPBank", "88002", LocalDate.of(2026, 10, 1),
                100_000L, "VNPAY", "PAYOUT VNPAY STL-T1", "FT-1", "SHARED-E2E-999");

        ResolvedOrderLinks links = keyResolver.resolveFull(
                List.<OrderRecord>of(), List.<PaymentRecord>of(), List.<SettlementLineRecord>of(),
                List.of(stlMch1), List.of(stmtMch2));

        assertThat(links.bankConfirmedSettlementIds()).isEmpty();
        assertThat(links.bankStatementIdBySettlementId()).isEmpty();
    }

    @Test
    void enforcesAppendOnlyImmutabilityTriggerOnAppStateAuditLogs() {
        String logId = "LOG-TEST-IMMUTABLE-" + System.nanoTime();
        appJdbc.sql("""
                INSERT INTO audit_logs (log_id, merchant_id, request_id, order_id, actor, event_type, source_records_json, detail_masked, created_at)
                VALUES (?, 'MCH-018', NULL, 'ORD-00047', 'SYSTEM_TEST', 'RECON_DONE', '["ORD-00047"]', 'Test immutable log', '2026-12-17T00:00:00+07:00')
                """).param(logId).update();

        assertThatThrownBy(() -> appJdbc.sql("UPDATE audit_logs SET detail_masked = 'TAMPERED' WHERE log_id = ?")
                .param(logId).update())
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> appJdbc.sql("DELETE FROM audit_logs WHERE log_id = ?")
                .param(logId).update())
                .isInstanceOf(DataAccessException.class);
    }
}
