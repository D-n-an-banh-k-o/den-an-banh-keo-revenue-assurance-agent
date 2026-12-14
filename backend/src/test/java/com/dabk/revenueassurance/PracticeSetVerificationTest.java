package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;

import com.dabk.revenueassurance.domain.model.AppendixAEntitlementResult;
import com.dabk.revenueassurance.engine.AppendixAEngineService;
import com.dabk.revenueassurance.engine.ContractFeeCalculator;
import com.dabk.revenueassurance.engine.SandboxCalendar;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class PracticeSetVerificationTest {

    @Autowired
    private AppendixAEngineService appendixAEngineService;

    @Autowired
    private ContractFeeCalculator feeCalculator;

    @Autowired
    private SandboxCalendar sandboxCalendar;

    @Value("${app.practice-set-path}")
    private String practiceSetPath;

    @Test
    void matchesAll50OrdersInPracticeSetExactVndAndDates() throws Exception {
        Path csvPath = Path.of(practiceSetPath).toAbsolutePath().normalize();
        assertThat(Files.exists(csvPath))
                .as("practice_t2_payouts.csv must exist at %s", csvPath)
                .isTrue();

        List<String> lines = Files.readAllLines(csvPath);
        assertThat(lines).hasSize(51); // 1 header + 50 orders

        Map<String, AppendixAEntitlementResult> results = appendixAEngineService.evaluateAllOrders();
        assertThat(results).hasSize(2400);

        List<String> mismatches = new ArrayList<>();
        int verifiedCount = 0;

        for (int i = 1; i < lines.size(); i++) {
            String[] cols = lines.get(i).split(",", -1);
            String orderId = cols[0].strip();
            Long expectedNet = JdbcValueHelper.safeLong(cols[1]);
            LocalDate expectedDate = JdbcValueHelper.safeDate(cols[2]);

            AppendixAEntitlementResult actual = results.get(orderId);
            assertThat(actual).as("Result must exist for %s", orderId).isNotNull();

            if (!java.util.Objects.equals(expectedNet, actual.contractualNetVnd())
                    || !java.util.Objects.equals(expectedDate, actual.expectedPayoutDate())) {
                mismatches.add(String.format(
                        "%s: expected=(net=%s, date=%s) actual=(net=%s, date=%s)",
                        orderId, expectedNet, expectedDate,
                        actual.contractualNetVnd(), actual.expectedPayoutDate()));
            }
            verifiedCount++;
        }

        assertThat(verifiedCount).isEqualTo(50);
        assertThat(mismatches)
                .as("All 50 practice orders must match 100%% without hardcoding")
                .isEmpty();

        // Explicit assertions on critical edge cases inside the 50 practice orders:
        // 1) ORD-00223: CARD fee overcharge -> indeterminate rail (official net=null, exposure fallback CARD_DOM, date=2026-09-11)
        AppendixAEntitlementResult ord223 = results.get("ORD-00223");
        assertThat(ord223.railIndeterminate()).isTrue();
        assertThat(ord223.railAssumedDomestic()).isTrue();
        assertThat(ord223.contractualNetVnd()).isNull();
        assertThat(ord223.expectedPayoutDate()).isEqualTo(LocalDate.of(2026, 9, 11));

        // 2) ORD-00409: payment.order_id points to ORD-00408 while provider_order_ref resolves to ORD-00409
        AppendixAEntitlementResult ord409 = results.get("ORD-00409");
        assertThat(ord409.orderMappingMismatch()).isTrue();
        assertThat(ord409.contractualNetVnd()).isEqualTo(123900L);
        assertThat(ord409.expectedPayoutDate()).isEqualTo(LocalDate.of(2026, 9, 16));
    }

    @Test
    void verifiesCalendarHolidayRoundingAndOverdueRules() {
        // Rounding: (amt * bps + 5000) // 10000
        assertThat(feeCalculator.roundBps(45000L, 275)).isEqualTo(1238L);
        assertThat(feeCalculator.roundBps(137000L, 150)).isEqualTo(2055L);
        assertThat(feeCalculator.roundBps(137000L, 110)).isEqualTo(1507L);

        // National Day 2026-09-02 is excluded from business days
        assertThat(sandboxCalendar.isBusinessDay(LocalDate.of(2026, 9, 2))).isFalse();
        assertThat(sandboxCalendar.isBusinessDay(LocalDate.of(2026, 9, 3))).isTrue();
        assertThat(sandboxCalendar.isBusinessDay(LocalDate.of(2026, 9, 5))).isFalse(); // Saturday

        // Cutoff hour at 17:00 shifts to next business day
        ZonedDateTime beforeCutoff = ZonedDateTime.parse("2026-09-01T16:59:59+07:00");
        ZonedDateTime atCutoff = ZonedDateTime.parse("2026-09-01T17:00:00+07:00");
        assertThat(sandboxCalendar.computeBaseDate(beforeCutoff, 17)).isEqualTo(LocalDate.of(2026, 9, 1));
        // 2026-09-02 is holiday -> shifts to 2026-09-03
        assertThat(sandboxCalendar.computeBaseDate(atCutoff, 17)).isEqualTo(LocalDate.of(2026, 9, 3));

        // 3 fixed demonstration orders sanity check
        Map<String, AppendixAEntitlementResult> results = appendixAEngineService.evaluateAllOrders();
        AppendixAEntitlementResult ord47 = results.get("ORD-00047");
        AppendixAEntitlementResult ord373 = results.get("ORD-00373");
        AppendixAEntitlementResult ord2186 = results.get("ORD-02186");

        assertThat(ord47.contractualNetVnd()).isNotNull();
        assertThat(ord47.overdue()).isTrue();
        assertThat(ord373.contractualNetVnd()).isNotNull();
        assertThat(ord2186.expectedPayoutDate()).isNotNull();
        assertThat(ord2186.inTransit()).isTrue();
        assertThat(ord2186.overdue()).isFalse();
    }
}
