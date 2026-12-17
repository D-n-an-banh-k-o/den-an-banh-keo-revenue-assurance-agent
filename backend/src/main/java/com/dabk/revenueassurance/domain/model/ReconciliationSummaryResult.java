package com.dabk.revenueassurance.domain.model;

import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import java.util.List;
import java.util.Map;

public record ReconciliationSummaryResult(
        List<ReconciliationCaseResult> orderCases,
        List<NonSalesStatementResult> nonSalesStatements,
        List<PeriodAdjustmentResult> periodAdjustments,
        Map<RootCauseCode, Long> countsByRootCause,
        long executionTimeMs
) {
}
