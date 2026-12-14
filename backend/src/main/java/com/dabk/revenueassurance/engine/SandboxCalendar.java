package com.dabk.revenueassurance.engine;

import com.dabk.revenueassurance.domain.model.ContractRecord;
import com.dabk.revenueassurance.domain.model.OrderRecord;
import com.dabk.revenueassurance.domain.model.PaymentRecord;
import com.dabk.revenueassurance.domain.model.SlaPolicyRecord;
import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Deterministic sandbox business calendar and payout/overdue calculator (Appendix A).
 * Business days: Monday-Friday excluding 2026-09-02. Grace period: +1 business day.
 */
@Component
public class SandboxCalendar {

    public static final LocalDate AS_OF_DATE = LocalDate.of(2026, 12, 2);
    public static final Set<LocalDate> SANDBOX_HOLIDAYS = Set.of(LocalDate.of(2026, 9, 2));
    public static final int COD_SLA_BUSINESS_DAYS = 7;
    public static final int DEFAULT_GRACE_BUSINESS_DAYS = 1;

    public record PayoutSchedule(
            LocalDate baseDate,
            LocalDate expectedPayoutDate,
            LocalDate graceDeadline,
            boolean inTransit,
            boolean overdue
    ) {
    }

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        return !SANDBOX_HOLIDAYS.contains(date);
    }

    public LocalDate nextBusinessDay(LocalDate date) {
        LocalDate cursor = date.plusDays(1);
        while (!isBusinessDay(cursor)) {
            cursor = cursor.plusDays(1);
        }
        return cursor;
    }

    public LocalDate addBusinessDays(LocalDate startDate, int businessDays) {
        LocalDate cursor = startDate;
        for (int i = 0; i < businessDays; i++) {
            cursor = nextBusinessDay(cursor);
        }
        return cursor;
    }

    public LocalDate computeBaseDate(ZonedDateTime startTime, int cutoffHour) {
        ZonedDateTime vnTime = startTime.withZoneSameInstant(JdbcValueHelper.VN_ZONE);
        LocalDate date = vnTime.toLocalDate();
        if (!isBusinessDay(date) || vnTime.getHour() >= cutoffHour) {
            return nextBusinessDay(date);
        }
        return date;
    }

    public ZonedDateTime resolveStartTime(OrderRecord order, PaymentRecord payment) {
        if ("COD".equals(payment.methodCode())) {
            return order.orderTime();
        }
        return payment.completedAt() != null ? payment.completedAt() : payment.initiatedAt();
    }

    public PayoutSchedule calcExpectedPayoutDate(
            OrderRecord order,
            PaymentRecord payment,
            ContractRecord contract,
            SlaPolicyRecord slaPolicy) {
        if (payment == null || !payment.isSuccessfulCaptureOrCodCollected() || contract == null) {
            return new PayoutSchedule(null, null, null, false, false);
        }

        ZonedDateTime startTime = resolveStartTime(order, payment);
        LocalDate baseDate = computeBaseDate(startTime, contract.cutoffHour());
        int slaDays = "COD".equals(payment.methodCode())
                ? COD_SLA_BUSINESS_DAYS
                : contract.slaBusinessDays();
        LocalDate expectedPayoutDate = addBusinessDays(baseDate, slaDays);

        int graceDays = slaPolicy != null ? slaPolicy.graceBusinessDays() : DEFAULT_GRACE_BUSINESS_DAYS;
        LocalDate graceDeadline = addBusinessDays(expectedPayoutDate, graceDays);

        boolean overdue = AS_OF_DATE.isAfter(graceDeadline);
        boolean inTransit = !overdue;

        return new PayoutSchedule(baseDate, expectedPayoutDate, graceDeadline, inTransit, overdue);
    }
}
