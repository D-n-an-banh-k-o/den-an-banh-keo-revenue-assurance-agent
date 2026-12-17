package com.dabk.revenueassurance.domain.model;

import com.dabk.revenueassurance.domain.enums.BucketType;
import com.dabk.revenueassurance.domain.enums.PriorityTier;
import com.dabk.revenueassurance.domain.enums.RootCauseCode;
import java.time.LocalDate;
import java.util.List;

public record ReconciliationCaseResult(
        String caseId,
        String merchantId,
        String entityType,
        String orderId,
        String channelCode,
        String channelOrderRef,
        String providerCode,
        String methodCode,
        RootCauseCode rootCauseCode,
        PriorityTier priorityTier,
        BucketType bucket,
        boolean isException,
        long gmvVnd,
        long customerPayableVnd,
        Long contractualNetVnd,
        long actualSettledVnd,
        long openExposureVnd,
        LocalDate expectedPayoutDate,
        LocalDate graceDeadline,
        boolean inTransit,
        boolean overdue,
        boolean railAssumedDomestic,
        boolean affectsBooks,
        int approvalRequiredLevels,
        String defaultOwner,
        String contractId,
        List<String> paymentIds,
        List<String> settlementIds,
        List<String> bankStatementIds,
        List<String> shipmentIds,
        List<String> ticketIds,
        String findingSummary
) {
}
