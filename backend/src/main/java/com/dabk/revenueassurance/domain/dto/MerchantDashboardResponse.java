package com.dabk.revenueassurance.domain.dto;

import java.util.List;

public record MerchantDashboardResponse(
        MerchantOptionDto merchant,
        String asOfDate,
        String viewMode,
        DashboardKpiSummaryDto kpi,
        List<DashboardOrderItemDto> orders,
        List<NonSalesItemDto> nonSalesItems,
        String nonSalesAccountMasked,
        String ownerGreeting
) {
    public record MerchantOptionDto(
            String merchantId,
            String name,
            String businessTypeLabel,
            String bankLabel,
            boolean isHousehold,
            String accountMasked
    ) {
    }

    public record DashboardKpiSummaryDto(
            int totalOrdersCount,
            long totalRevenueVnd,
            int connectedChannelsCount,
            long redExposureVnd,
            int redCount,
            long yellowExposureVnd,
            int yellowCount,
            String yellowBreakdownLabel,
            long greenAmountVnd,
            int greenCount,
            double matchRate,
            long effectiveFeeBps,
            long deductionsVnd,
            double avgSettlementDays,
            int unresolvedCount,
            long openExposureVnd,
            long grossOpenExposureVnd,
            long customerMoneyExposureVnd,
            long merchantReceivableExposureVnd,
            long periodAdjustmentsVnd,
            double settledMatchRate,
            List<ChannelKpiDto> channelBreakdown,
            AgeingBucketsDto ageingBuckets,
            SalesVsNonSalesSummaryDto salesVsNonSales,
            RmRiskSignalsDto rmRiskSignals
    ) {
    }

    public record ChannelKpiDto(
            String channelCode,
            int ordersCount,
            long gmvVnd,
            int exceptionCount,
            double matchRate,
            long effectiveFeeBps,
            long deductionsVnd,
            long openExposureVnd,
            int inTransitCount,
            double avgSettlementDays
    ) {
    }

    public record AgeingBucketsDto(
            int bucket0To7DaysCount,
            long bucket0To7DaysVnd,
            int bucket8To30DaysCount,
            long bucket8To30DaysVnd,
            int bucket31To60DaysCount,
            long bucket31To60DaysVnd,
            int bucketOver60DaysCount,
            long bucketOver60DaysVnd,
            int inTransitCount,
            long inTransitVnd
    ) {
    }

    public record SalesVsNonSalesSummaryDto(
            int salesOrdersCount,
            long salesGmvVnd,
            long salesBankInflowVnd,
            int nonSalesCount,
            long nonSalesTotalAbsoluteVnd,
            long nonSalesNetVnd,
            long nonSalesInterestVnd,
            long nonSalesBankFeeVnd,
            long nonSalesCapitalInjectionVnd,
            double nonSalesSharePercent,
            int amlSignalCount
    ) {
    }

    public record RmRiskSignalsDto(
            int refundCount,
            double refundRatePercent,
            int chargebackCount,
            double chargebackRatePercent,
            int disputeOrTicketCount,
            double nonSalesRatioPercent,
            int amlSignalCount,
            List<String> signals
    ) {
    }

    public record DashboardOrderItemDto(
            String orderId,
            String merchantId,
            String bucket,
            String priorityTier,
            String rootCauseCode,
            String channelOrProvider,
            long openExposureVnd,
            long gmvVnd,
            int approvalRequiredLevels,
            boolean isInTransit,
            String expectedPayoutDateLabel,
            String graceNote,
            String buyerNameMasked,
            String buyerPhoneMasked,
            String shipAddressMasked,
            String accountantSummary,
            String ownerSummary,
            String ctaLabelAccountant,
            String ctaLabelOwner,
            EvidenceRecordsDto evidenceRecords
    ) {
    }

    public record NonSalesItemDto(
            String labelAccountant,
            String labelOwner,
            long amountVnd,
            String noteBadge
    ) {
    }
}
