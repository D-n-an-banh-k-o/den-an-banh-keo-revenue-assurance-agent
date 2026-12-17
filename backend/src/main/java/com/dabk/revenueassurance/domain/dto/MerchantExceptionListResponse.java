package com.dabk.revenueassurance.domain.dto;

import java.util.List;

public record MerchantExceptionListResponse(
        String merchantId,
        String asOfDate,
        int totalOrdersCount,
        int totalExceptionCount,
        int inTransitCount,
        long customerMoneyExposureVnd,
        long merchantReceivableExposureVnd,
        long netOpenExposureVnd,
        List<ExceptionOrderItemDto> exceptions,
        List<ExceptionOrderItemDto> inTransitOrders
) {
    public record ExceptionOrderItemDto(
            String orderId,
            String merchantId,
            String bucket,
            String priorityTier,
            String rootCauseCode,
            String rootCauseLabelVi,
            String channelCode,
            String providerCode,
            String methodCode,
            long gmvVnd,
            Long contractualNetVnd,
            long actualSettledVnd,
            long openExposureVnd,
            String expectedPayoutDate,
            String graceDeadline,
            boolean isInTransit,
            boolean isException,
            boolean affectsBooks,
            int approvalRequiredLevels,
            String defaultOwner,
            String findingSummary,
            EvidenceRecordsDto evidenceRecords
    ) {
    }
}
